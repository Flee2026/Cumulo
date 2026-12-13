package cumulo.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import cumulo.core.md.MdAssets
import java.io.File

/**
 * 数据库打开与迁移执行器（DBDD §4）。
 *
 * ### 为什么手写而不用 Room
 *
 * NFR-MAINT-04：不得引入 ORM；schema 由 SQL 文件单一事实源持有。
 * 迁移是**手写 SQL、单调递增版本，并记录校验和**——
 * 校验和记在 `schema_migrations.checksum`，供 CI 核对"线上跑的到底是哪一份"。
 *
 * ### 迁移的校验和为什么必须落库
 *
 * 只记 version 不记 checksum，会出现"版本号没变但内容被改了"的情况：
 * 有人直接改了已发布的迁移脚本，老库不会重跑、新库用新结构，
 * 两边在同一 version 下有不同的表，且**不会报错**。
 */
object CumuloDatabase {

    private const val DB_NAME = "cumulo.db"

    /** schema 版本号。**每次新增迁移文件必须同步加一**，否则 Android 不会触发 onUpgrade。
     *
     * V1 至 V11 是单调迁移，已发布脚本通过 checksum 校验，不能改写。
     */
    const val SCHEMA_VERSION = 13

    /** 迁移脚本：版本号 → SQL 资源路径。**单调递增，不得修改已发布的条目。 */
    private val MIGRATIONS: List<Pair<Int, String>> = listOf(
        1 to "db/migrations/0001_initial_schema.sql",
        2 to "db/migrations/0002_consolidate_schema.sql",
        3 to "db/migrations/0003_stars_repeat_festivals.sql",
        4 to "db/migrations/0004_due_seconds.sql",
        5 to "db/migrations/0005_repeat_year_months.sql",
        6 to "db/migrations/0006_holiday_key_kind.sql",
        7 to "db/migrations/0007_trash_and_timeline_order.sql",
        8 to "db/migrations/0008_drop_timeline_order.sql",
        9 to "db/migrations/0009_dimension_subject.sql",
        10 to "db/migrations/0010_drop_occurrence_local_display.sql",
        11 to "db/migrations/0011_todo_order_and_drop_dimension_color.sql",
        12 to "db/migrations/0012_reminder_deliveries.sql",
        13 to "db/migrations/0013_reminder_series.sql",
    )

    private const val LEGACY_REFERENCE_REPAIR_SQL = """
        DELETE FROM android_alarms
        WHERE schedule_id IN (
            SELECT id FROM schedules WHERE NOT EXISTS (
                SELECT 1 FROM items WHERE items.id = schedules.item_id
            )
        ) OR occurrence_id IN (
            SELECT id FROM occurrences WHERE schedule_id IN (
                SELECT id FROM schedules WHERE NOT EXISTS (
                    SELECT 1 FROM items WHERE items.id = schedules.item_id
                )
            )
        );
        DELETE FROM occurrences WHERE schedule_id IN (
            SELECT id FROM schedules WHERE NOT EXISTS (
                SELECT 1 FROM items WHERE items.id = schedules.item_id
            )
        );
        DELETE FROM schedules WHERE NOT EXISTS (
            SELECT 1 FROM items WHERE items.id = schedules.item_id
        );
        DELETE FROM item_dimensions WHERE NOT EXISTS (
            SELECT 1 FROM items WHERE items.id = item_dimensions.item_id
        );
        UPDATE items SET parent_id = NULL
        WHERE parent_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM items parent WHERE parent.id = items.parent_id
        );
    """

    /**
     * 出厂默认资产。**不再是 SQL 种子**。
     *
     * 维度定义原本是 `db/seeds/V1__dimensions.sql`，已删除并改为
     * `assets/dimensions.md`——用户要求「维度这些计划在代码实现上应该表现为 md 文件」，
     * 且这个文件同时是导入导出格式，用一份解析器即可，不必 SQL 与 Markdown 各一套。
     *
     * 节假日同理：`assets/holidays/<year>.md`。
     * 未收录年份不写文件——周末由 `Holidays` 按日期算，不需要数据。
     */
    private const val ASSET_DIMENSIONS = "dimensions.md"

    fun open(context: Context): SupportSQLiteDatabase {
        // 进程内**唯一** helper。
        //
        // 之前每次 open 都 new 一个 helper，于是通知接收端（AlarmFiredReceiver /
        // NotifyActionReceiver）各自持有一条连接，界面又持有一条。多条连接意味着：
        // ① B 连接做 DDL 时 A 连接的语句缓存不会失效（就是上面那个崩溃）；
        // ② `BEGIN IMMEDIATE` 的锁竞争范围变得不明确。
        // 单连接把这两个问题一起消掉。
        val helper = synchronized(this) {
            helperRef ?: run {
                val config = SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(DB_NAME)
                    .callback(Callback(context))
                    .build()
                FrameworkSQLiteOpenHelperFactory().create(config).also { helperRef = it }
            }
        }
        val db = helper.writableDatabase
        // 迁移之后重开一次连接。**这不是修某个 bug，而是消除一整类风险**：
        // 迁移跑的是 DDL（建表 / DROP / RENAME），而 `SQLiteSession` 会缓存
        // prepared statement——缓存里的 program 是按**迁移前**的 schema 编译的。
        // 目前 Android 侧会在 schema cookie 变化时自行失效缓存，
        // 但那依赖框架实现细节；显式 `close()` 重开让我们不必依赖它。
        //
        // 真正的 `items_v2` 崩溃另有其因（外键自引用在 RENAME 时没被改写，
        // 见 V2 迁移里的注释），**不是**这里的问题——别把两件事混为一谈。
        return if (upgraded.getAndSet(false)) {
            helper.close()
            helper.writableDatabase
        } else {
            db
        }
    }

    /** 进程内唯一的 helper。**必须唯一**：多个 helper = 多条连接。 */
    @Volatile
    private var helperRef: SupportSQLiteOpenHelper? = null

    /** 迁移是否跑过 DDL。由 [Callback] 置位、[open] 读取并清零。 */
    private val upgraded = java.util.concurrent.atomic.AtomicBoolean(false)

    private class Callback(private val context: Context) :
        SupportSQLiteOpenHelper.Callback(SCHEMA_VERSION) {

        /**
         * 连接级 PRAGMA。**必须在任何业务语句之前执行**。
         *
         * 本项目启用 WAL，`BEGIN IMMEDIATE` 不挡读者；SQLite 默认 `foreign_keys=OFF`，
         * 不打开的话 schema 里的 REFERENCES 全是装饰，DELETE 会留下孤儿行。
         */
        override fun onOpen(db: SupportSQLiteDatabase) {
            super.onOpen(db)
            // journal_mode returns the selected mode as a row, so it must use query().
            db.query("PRAGMA journal_mode=WAL").use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0).equals("wal", ignoreCase = true)) {
                    "SQLite did not enable WAL mode"
                }
            }
            db.execSQL("PRAGMA foreign_keys=ON")
            db.execSQL("PRAGMA synchronous=NORMAL")
            db.query("PRAGMA busy_timeout=5000").use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 5000) {
                    "SQLite did not apply the busy timeout"
                }
            }
            seedHolidays(db)
        }

        override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL("PRAGMA foreign_keys=ON")
            applyAll(db, from = 0)
            seedDimensionsIfEmpty(db)
            // 全新库同样跑过 DDL，连接也要重建（理由见 [open]）。
            upgraded.set(true)
        }

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
            applyAll(db, from = oldVersion)
            repairLegacyReferences(db)
            upgraded.set(true)
            // ⚠ 节假日**必须在升级时也播种**（真机首装实测的缺陷）。
            // 节假日是**参考数据**，不是用户数据：它每年由国务院发文，
            // 用户既不产生也不编辑它。所以"库里没有"就一定是缺数据，而不是"用户清空了"。
            //
            // 之前只挂在 onCreate 上，结果 V1 老用户升级后 `holidays` 是空表——
            // 日历上的"节假日标绿"**静默失效**，而界面不会报任何错：
            // 绿色圆点只是不出现，看起来像"这个月没有节假日"。
            // 播种用 INSERT OR REPLACE，所以重复执行是幂等的。
            // 维度相反：**不**在升级时补播（见 [seedDimensionsIfEmpty]）。
        }

        /** SQLiteOpenHelper owns the surrounding create/upgrade transaction. */
        private fun applyAll(db: SupportSQLiteDatabase, from: Int) {
            for ((version, assetPath) in MIGRATIONS) {
                val assetBytes = context.assets.open(assetPath).use { it.readBytes() }
                MigrationIntegrity.verifyAsset(assetPath.substringAfterLast('/'), assetBytes)
                val sql = String(assetBytes, Charsets.UTF_8)
                val checksum = MigrationIntegrity.sha256(assetBytes)
                verifyChecksum(db, version, checksum, requireRecorded = version <= from)
                if (version <= from) continue
                execScript(db, sql)
                db.execSQL(
                    "INSERT OR REPLACE INTO schema_migrations (version, applied_at, checksum) VALUES (?,?,?)",
                    arrayOf<Any?>(version, System.currentTimeMillis(), checksum),
                )
            }
        }

        private fun repairLegacyReferences(db: SupportSQLiteDatabase) {
            // V2 filtered legacy items; FK cascades cannot run before onOpen enables them.
            for (statement in splitSqlStatements(LEGACY_REFERENCE_REPAIR_SQL)) {
                db.execSQL(statement)
            }
            db.query("PRAGMA foreign_key_check").use { violations ->
                check(!violations.moveToFirst()) { "Migration left unresolved foreign key references" }
            }
        }

        /**
         * 出厂默认维度。**只在维度表为空时写**，且**只在 [onCreate] 调用**。
         *
         * 升级时绝不补播：维度是用户数据——他可以改名、改色、甚至删掉某个维度，
         * 升级后把出厂的 5 个塞回去，等于把用户明确删掉的东西还给他，
         * 而"删掉的维度又出现了"比"新装时没有那个维度"更让人困惑。
         */
        private fun seedDimensionsIfEmpty(db: SupportSQLiteDatabase) {
            val count = db.query("SELECT COUNT(*) FROM dimensions").use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
            if (count > 0) return

            for (d in MdAssets.parseDimensions(context.readAssetText(ASSET_DIMENSIONS))) {
                db.execSQL(
                    "INSERT INTO dimensions (key, name, sort_order) VALUES (?,?,?)",
                    arrayOf<Any?>(d.key, d.name, d.sortOrder),
                )
            }
        }

        /**
         * 出厂节假日。**幂等**（`INSERT OR REPLACE`），onCreate 与 onUpgrade 都调。
         *
         * 未收录年份不写文件——缺失是正常状态：那一年只有"周末"规则，
         * 而周末是 `Holidays` 按日期算的，不需要数据。
         */
        private fun seedHolidays(db: SupportSQLiteDatabase) {
            val paths = context.assets.list("holidays")
                ?.filter { it.endsWith(".md") }
                ?.sorted()
                .orEmpty()
                .map { "holidays/$it" }
            db.beginTransaction()
            try {
                db.execSQL("DELETE FROM holidays WHERE is_custom = 0")
                for (path in paths) {
                    for (h in MdAssets.parseHolidays(context.readAssetText(path), path)) {
                        db.execSQL(
                            "INSERT OR REPLACE INTO holidays (local_date, name, kind) VALUES (?,?,?)",
                            arrayOf<Any?>(h.localDate, h.name, h.kind),
                        )
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        /** Foreign keys stay disabled during helper upgrades; onOpen enables them after commit. */
        private fun execScript(db: SupportSQLiteDatabase, sql: String) {
            db.execSQL("PRAGMA foreign_keys=OFF")
            try {
                for (stmt in splitSqlStatements(sql)) {
                    if (stmt.isBlank()) continue
                    db.execSQL(stmt)
                }
            } finally {
                db.execSQL("PRAGMA foreign_keys=ON")
            }
        }

        private fun verifyChecksum(
            db: SupportSQLiteDatabase,
            version: Int,
            expected: String,
            requireRecorded: Boolean,
        ) {
            db.query(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'schema_migrations'",
            ).use { tables ->
                if (!tables.moveToFirst()) {
                    check(!requireRecorded) { "Migration V$version has no recorded checksum" }
                    return
                }
            }
            db.query(
                "SELECT checksum FROM schema_migrations WHERE version = ?",
                arrayOf(version),
            ).use { c ->
                if (c.moveToFirst()) {
                    val recorded = c.getString(0)
                    if (recorded != expected) {
                        throw IllegalStateException(
                            "Migration V$version checksum mismatch: expected $expected but recorded $recorded. " +
                                "Do not modify published migrations; add a new version instead.",
                        )
                    }
                } else {
                    check(!requireRecorded) { "Migration V$version checksum is missing" }
                }
            }
        }

    }


    /** 导入前的自动备份目录。失败即中止导入，所以它必须先于任何写入存在。 */
    fun backupRoot(context: Context): File =
        File(context.filesDir, "pre-import-backups").apply { mkdirs() }
}
