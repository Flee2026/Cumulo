package cumulo.data

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.command.Command
import cumulo.core.transaction.TxPlan
import cumulo.core.transaction.TxStep
import cumulo.core.transaction.LockOrder
import cumulo.core.transaction.TxTemplate

/**
 * T09：事务模板执行器（DBDD §5.2 四步 + SDD §5.1.5 U-6 锁序）。
 *
 * 它只负责三件事——**事务边界、四步顺序、失败回滚**。SQL 由调用方按步骤写出，
 * 判定逻辑在领域层（`cumulo.core.transaction`）。刻意不碰任何一条具体 SQL：
 * 一旦这里开始拼 SQL，四步就会变成"谁都能往里塞一句"的口袋，顺序也就守不住了。
 *
 * ### 为什么是 `beginTransactionNonExclusive`
 *
 * Android 上这两个方法的行为和名字相反，是本项目最容易写错的一行：
 *
 * | 调用 | 实际 SQL |
 * |---|---|
 * | `beginTransaction()` | `BEGIN EXCLUSIVE` |
 * | `beginTransactionNonExclusive()` | `BEGIN IMMEDIATE` ← 设计要的就是这个 |
 *
 * **容易误判的一点**：`EXCLUSIVE` 这个名字让人以为"连读者也挡住"。
 * 在 **WAL 模式**下并不是——WAL 的核心特性就是读不阻塞写、写不阻塞读，
 * 所以本库开启 WAL 时两者都不挡读者。真正的差别在别处：
 *
 * `IMMEDIATE` 的价值是它在**第一次写之前**就拿到写锁，
 * 于是从根上消除了"读事务升级为写事务"这条死锁路径。默认事务是 deferred 的，
 * 先 SELECT 再 UPDATE 就会撞上 `SQLITE_BUSY_SNAPSHOT`。
 * 而 `EXCLUSIVE` 在**未开 WAL** 时才额外阻止其他连接的读——本项目启用 WAL，
 * 所以这里选 `NonExclusive` 是为了拿到"立即写锁"这个语义，不是为了"允许并发读"。
 *
 * ### 关于 U-6 锁序
 *
 * SQLite 是单写者，`BEGIN IMMEDIATE` 已经在**库级别**串行化了所有写入，
 * 所以这里不需要（也没有）逐表 `LOCK TABLE`。锁序仍然作为契约存在，理由有二：
 * 一是阶段 B（Rusqlite）与将来的附加库/多连接场景下它会重新变得关键；
 * 二是它防止"不同命令用不同顺序批量更新"这种写法被引入——
 * 而 `TxPlan` 在构造时就强制了顺序，写错顺序的计划压根造不出来。
 */
class SettlementTransaction(private val db: SupportSQLiteDatabase) {

    /**
     * 按四步模板执行一条命令。
     *
     * @param step 依次以每个 `TxStep` 回调；调用方在该步骤内执行自己的 SQL。
     *             任一回调抛错即整体回滚（`setTransactionSuccessful` 不被调用）。
     *             预期内的拒绝（如幂等键命中、补签撞当日已完成）应在 step 内自行短路，不抛错。
     * @return 已提交返回 true。
     */
    fun execute(command: Command, step: (TxStep) -> Unit): Boolean {
        // 计划由命令唯一推导，**不开放给调用方指定**：锁序与四步顺序是契约的一部分，
        // 能外部传入就等于留了一条"用错顺序"的路。
        val plan = TxPlan.of(command)
        // ⚠ 必须在 begin 之前：SQLite 的 `PRAGMA foreign_keys` 在事务内是 no-op，
        // 放在 begin 之后不会报错但完全不生效——那正是"外键看起来开了、实际没开"的由来。
        // 不能依赖调用方记得调 ensureForeignKeysOn()：漏一次就是一批静默的孤儿行。
        ensureForeignKeysOn()
        db.beginTransactionNonExclusive()      // = BEGIN IMMEDIATE，见类注释
        return try {
            for (s in plan.steps) step(s)
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()                // 未标记成功即回滚：闹钟租约、投影、事件一起撤
        }
    }

    /** Execute a command sequence under one transaction boundary. */
    fun executeBatch(commands: List<Command>, step: (Int, Command, TxStep) -> Unit): Boolean {
        if (commands.isEmpty()) return true
        val locks = LockOrder.sorted(commands.flatMap { TxPlan.of(it).locks })
        val plan = TxPlan(steps = TxTemplate.STEPS, locks = locks)
        ensureForeignKeysOn()
        db.beginTransactionNonExclusive()
        return try {
            for ((index, command) in commands.withIndex()) {
                for (txStep in plan.steps) step(index, command, txStep)
            }
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * 打开连接后必须调用一次（DBDD 决策 0）：SQLite 与 Android 的 `foreign_keys` 默认都是 **OFF**，
     * 未开启时全部 `ON DELETE CASCADE` **静默失效**——删 Item 会留下孤儿行且不报错。
     */
    fun ensureForeignKeysOn() {
        db.execSQL("PRAGMA foreign_keys = ON")
    }
}
