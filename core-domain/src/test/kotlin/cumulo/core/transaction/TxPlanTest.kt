package cumulo.core.transaction

import cumulo.core.command.ClearAll
import cumulo.core.command.AdjustDimension
import cumulo.core.command.Command
import cumulo.core.command.CompleteBubble
import cumulo.core.command.DeleteItem
import cumulo.core.command.DismissOccurrence
import cumulo.core.command.ImportMarkdown
import cumulo.core.command.PurgeTrash
import cumulo.core.command.PurgeTrashRoots
import cumulo.core.command.ResetToDefaults
import cumulo.core.command.RescheduleOccurrence
import cumulo.core.command.RestoreItem
import cumulo.core.command.SkipBubble
import cumulo.core.command.SetCompletionState
import cumulo.core.command.SnoozeOccurrence
import cumulo.core.command.UndoCompletion
import cumulo.core.command.UpsertItem
import cumulo.core.command.UpsertSchedule
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.RepeatSpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 事务模板的领域契约：**锁序即并发语义，步骤序即数据正确性**。
 *
 * ### 死锁不是因为锁太多，而是因为两条路径拿锁的顺序不同（U-6）
 *
 * 所以下面的断言不是"锁要够"，而是"**顺序必须规范**"——
 * 锁集合可以随命令变化，顺序不能。
 *
 * ### 事务只有四步，且缺一不可
 *
 * `TAKE_SEQ → WRITE_EVENT → REFRESH_DIMENSION_TOTALS → RESCHEDULE`。
 * 只要求"出现的步骤顺序正确"是不够的：那等于允许漏掉 `RESCHEDULE`，
 * 造成闹钟租约与事件流分闸。所以 [TxPlan] 要求与模板**逐位相等**。
 */
class TxPlanTest {

    private companion object {
        const val TZ = "Asia/Shanghai"
        const val NOW = 1_800_000_000_000L
    }

    private fun item(id: String = "itm_1", subtype: TaskSubtype? = TaskSubtype.HABIT) = Item(
        id = id, kind = ItemKind.TASK, taskSubtype = subtype, title = "跑步",
        createdAt = NOW, updatedAt = NOW,
    )

    /** 每一条 `Command` 子类型各一个实例。新增命令而忘了加入这个清单，
     *  下面"全覆盖"那条断言会因为 `commands.size` 不变而无法察觉——
     *  所以清单本身与 `Command` 的子类数对照，见 `命令清单覆盖了全部子类型`。 */
    private val commands: List<Command> = listOf(
        UpsertItem(item()),
        UpsertItem(item(), linkedMapOf("body" to 3.0), UpsertSchedule("sch_1", RepeatSpec.daily(), "09:00", TZ)),
        CompleteBubble("itm_1", "occ_1", linkedMapOf("body" to 3.0), NOW, TZ, "op_1"),
        AdjustDimension("body", 10.0, NOW, TZ, "adj_1"),
        SkipBubble("itm_1", "occ_1"),
        SetCompletionState("itm_1", complete = false, atUtcMs = NOW),
        UndoCompletion("itm_1", "2027-09-20", "ev_1", "op_1"),
        RescheduleOccurrence("occ_1", 540),
        SnoozeOccurrence("occ_1", NOW + 600_000L),
        DismissOccurrence("occ_1"),
        PurgeTrashRoots(listOf("item-1")),
        DeleteItem("itm_1"),
        RestoreItem("itm_1"),
        PurgeTrash(NOW),
        ImportMarkdown(fileCount = 5, itemCount = 9, eventCount = 0, dimensionCount = 5),
        ClearAll,
        ResetToDefaults,
    )

    // ── 全覆盖 ──────────────────────────────────────────────────────────────

    @Test
    fun `命令清单覆盖了全部子类型`() {
        // `TxTemplate.locksFor` 是一个穷尽的 `when`：新增 Command 子类时编译器会强制补分支，
        // 但**不会**强制补一条测试。这里的显式名单才是"每条命令都被验过"的依据。
        val covered = commands.map { it::class }.toSet()
        assertEquals(
            setOf(
                "UpsertItem", "CompleteBubble", "AdjustDimension", "SkipBubble", "SetCompletionState", "UndoCompletion",
                "RescheduleOccurrence", "SnoozeOccurrence", "DismissOccurrence",
                "PurgeTrashRoots", "DeleteItem", "RestoreItem", "PurgeTrash",
                "ImportMarkdown", "ClearAll", "ResetToDefaults",
            ),
            covered.map { it.simpleName }.toSet(),
            "命令清单必须逐个覆盖 Command 的全部直接子类型",
        )
        // 带排期与不带排期的 UpsertItem 走的是不同分支，两个都要在
        assertEquals(17, commands.size, "16 个子类型 + 带排期的 UpsertItem 变体")
    }

    @Test
    fun `每条命令都能造出计划，且锁序规范`() {
        for (c in commands) {
            val plan = TxPlan.of(c)
            assertTrue(plan.locks.isNotEmpty(), "${c::class.simpleName} 必须至少锁一张表")
            assertTrue(LockOrder.isCanonical(plan.locks), "${c::class.simpleName} 的锁序非规范序：${plan.locks}")
            assertEquals(TxTemplate.locksFor(c), plan.locks, "${c::class.simpleName} 的锁集与模板不一致")
        }
    }

    @Test
    fun `每条命令的锁序都是全局序的子序列`() {
        // 逐条验证：任一计划的锁序列在全局序列里的下标必须递增。
        // 这是 U-6 唯一需要被反复确认的性质。
        for (c in commands) {
            val plan = TxPlan.of(c)
            val idx = plan.locks.map { LockOrder.CANONICAL.indexOf(it) }
            assertEquals(idx.sorted(), idx, "${c::class.simpleName} 的锁序非递增：${plan.locks}")
        }
    }

    @Test
    fun `任意输入顺序都归一到同一把锁序`() {
        val shuffled = listOf(
            LockTarget.ANDROID_ALARMS, LockTarget.APP_META, LockTarget.ITEMS,
            LockTarget.BEHAVIOR_EVENTS, LockTarget.OCCURRENCES, LockTarget.HOLIDAYS,
        )
        val a = LockOrder.sorted(shuffled)
        assertEquals(a, LockOrder.sorted(shuffled.reversed()), "同一集合的任意排列必须得到相同锁序")
        assertEquals(a, LockOrder.sorted(a + a), "重复元素必须去重")
        assertEquals(LockTarget.entries.toList(), LockOrder.sorted(LockTarget.entries.toList()))
        assertTrue(LockOrder.isCanonical(a))
    }

    @Test
    fun `两条并发主路径对共享表的加锁顺序完全相同`() {
        // 「完成」与「删除条目」是唯一两条都写 events/occurrences/items 的路径。
        // 它们共享的锁若顺序不同，必成环——死锁的定义。
        val complete = TxPlan.of(commands[2]).locks
        val delete = TxPlan.of(DeleteItem("itm_1")).locks
        val shared = complete.filter { it in delete }
        assertEquals(shared, delete.filter { it in complete }, "共享锁的加锁顺序必须同向")
        assertTrue(shared.isNotEmpty(), "两条路径必须有共享锁，否则这条断言是空的")
    }

    @Test
    fun `少锁一张表就是错的——删除必须覆盖闹钟与排期`() {
        val delete = TxTemplate.locksFor(DeleteItem("itm_1"))
        for (t in listOf(LockTarget.ITEMS, LockTarget.SCHEDULES, LockTarget.OCCURRENCES, LockTarget.ANDROID_ALARMS)) {
            assertTrue(t in delete, "删除路径必须锁 $t：少锁任一都可能与『完成』路径在同一张表上交叉")
        }
    }

    // ── 构造即校验 ──────────────────────────────────────────────────────────

    @Test
    fun `非规范锁序的计划造不出来`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            TxPlan(locks = listOf(LockTarget.BEHAVIOR_EVENTS, LockTarget.APP_META))
        }
        assertTrue(e.message!!.contains("锁序"), "错误信息要说清是锁序问题：${e.message}")
        assertThrows(IllegalArgumentException::class.java) { TxPlan(locks = emptyList()) }
    }

    @Test
    fun `漏掉一步的计划造不出来`() {
        // 允许漏 RESCHEDULE 会造成闹钟租约与事件流分闸：
        // 用户改了时间点，闹钟还按旧时刻响，且不报错。
        for (dropped in TxTemplate.STEPS) {
            val steps = TxTemplate.STEPS.filter { it != dropped }
            assertThrows(IllegalArgumentException::class.java) {
                TxPlan(steps = steps, locks = listOf(LockTarget.APP_META))
            }
        }
    }

    @Test
    fun `步骤乱序与步骤追加同样被拒`() {
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan(
                steps = listOf(TxStep.WRITE_EVENT, TxStep.TAKE_SEQ),
                locks = listOf(LockTarget.APP_META),
            )
        }
        val extra = TxTemplate.STEPS + TxStep.RESCHEDULE
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan(steps = extra, locks = listOf(LockTarget.APP_META))
        }
    }

    @Test
    fun `四步顺序固定：先取 seq 再写事件，最后重排闹钟`() {
        assertEquals(
            listOf(
                TxStep.TAKE_SEQ, TxStep.WRITE_EVENT,
                TxStep.REFRESH_DIMENSION_TOTALS, TxStep.RESCHEDULE,
            ),
            TxTemplate.STEPS,
            "事务是四步，不是六步——连续天数与成就那两步随对应功能一起删掉了",
        )
        // 写事件时 seq 必须已被占用，所以 TAKE_SEQ 必须是第一步。
        assertTrue(TxTemplate.STEPS.indexOf(TxStep.TAKE_SEQ) < TxTemplate.STEPS.indexOf(TxStep.WRITE_EVENT))
        assertEquals(TxStep.RESCHEDULE, TxTemplate.STEPS.last(),
            "RESCHEDULE 是最后一步：它必须与本次写入的最终状态一致")
    }

    @Test
    fun `默认计划就是完整四步`() {
        assertEquals(TxTemplate.STEPS, TxPlan.of(commands[0]).steps,
            "TxPlan.of 不得裁掉任何步骤")
    }

    // ── 构造即校验之外的参数前置条件 ────────────────────────────────────────

    @Test
    fun `撤销缺三个必填字段各自报错`() {
        // 撤销是追加补偿事件而不是 UPDATE：缺目标事件 id 就无从补偿，
        // 缺日期就定位不到，缺 clientOpId 就可能重复计入。
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan.of(UndoCompletion("itm_1", "2027-09-20", "  ", "op_1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan.of(UndoCompletion("itm_1", "", "ev_1", "op_1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan.of(UndoCompletion("itm_1", "2027-09-20", "ev_1", ""))
        }
    }

    @Test
    fun `撤销事务必须锁住事件表`() {
        // 少这把锁，补偿事件与原始事件就可能并发写入，幂等判定失去依据。
        assertTrue(
            LockTarget.BEHAVIOR_EVENTS in TxTemplate.locksFor(
                UndoCompletion("itm_1", "2027-09-20", "ev_1", "op_1"),
            ),
        )
    }

    @Test
    fun `完成状态修正只锁定实际写入的状态表`() {
        assertEquals(
            listOf(LockTarget.ITEMS),
            TxPlan.of(SetCompletionState("itm_1", complete = false, atUtcMs = NOW)).locks,
        )
        assertEquals(
            listOf(LockTarget.OCCURRENCES),
            TxPlan.of(SetCompletionState("itm_1", "occ_1", false, NOW)).locks,
        )
    }

    @Test
    fun `完成缺 clientOpId 报错`() {
        // 连点多次会重复施加数值：clientOpId 是"这次交互"的唯一标识，缺了就没有幂等键。
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan.of(CompleteBubble("itm_1", "occ_1", linkedMapOf("body" to 3.0), NOW, TZ, ""))
        }
        assertEquals(
            listOf(LockTarget.APP_META, LockTarget.BEHAVIOR_EVENTS, LockTarget.DIMENSION_STATE,
                LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS, LockTarget.OCCURRENCES,
                LockTarget.ANDROID_ALARMS),
            TxPlan.of(CompleteBubble("itm_1", "occ_1", emptyMap(), NOW, TZ, "op_1")).locks,
            "完成是唯一同时写事实、派生值与闹钟租约的命令，锁集合不得缩水",
        )
    }

    @Test
    fun `调整维度锁住事件与派生值，缺字段报错`() {
        val command = AdjustDimension("body", 10.0, NOW, TZ, "adj_1")
        assertEquals(
            listOf(
                LockTarget.APP_META,
                LockTarget.BEHAVIOR_EVENTS,
                LockTarget.DIMENSION_STATE,
            ),
            TxTemplate.locksFor(command),
        )
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan.of(AdjustDimension("", 10.0, NOW, TZ, "adj_1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan.of(AdjustDimension("body", 0.0, NOW, TZ, "adj_1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TxPlan.of(AdjustDimension("body", 10.0, NOW, TZ, ""))
        }
    }

    @Test
    fun `创建不带排期时不锁排期表`() {
        // 不锁比乱锁便宜，但也不能锁错：锁了不写的表会白占等待时间。
        assertEquals(
            listOf(LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS),
            TxTemplate.locksFor(UpsertItem(item())),
        )
        assertEquals(
            listOf(LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS, LockTarget.SCHEDULES),
            TxTemplate.locksFor(
                UpsertItem(item(), emptyMap(), UpsertSchedule("sch_1", RepeatSpec.daily(), "09:00", TZ)),
            ),
        )
    }

    @Test
    fun `跳过与忽略都不写事件——锁集合刻意不同`() {
        // 二者都不碰 behavior_events；它们的差别在 OCCURRENCES 之外的闹钟租约：
        // dismiss 时该租约已是 fired，再去动它只会与 snooze 路径交叉。
        assertEquals(
            listOf(LockTarget.OCCURRENCES, LockTarget.ANDROID_ALARMS),
            TxTemplate.locksFor(SnoozeOccurrence("occ_1", NOW)),
        )
        assertEquals(listOf(LockTarget.OCCURRENCES), TxTemplate.locksFor(DismissOccurrence("occ_1")))
        assertEquals(listOf(LockTarget.ITEMS, LockTarget.OCCURRENCES), TxTemplate.locksFor(SkipBubble("itm_1", "occ_1")))
        assertNotEquals(
            TxTemplate.locksFor(SnoozeOccurrence("occ_1", NOW)),
            TxTemplate.locksFor(DismissOccurrence("occ_1")),
            "二者不是笔误：snooze 要重排闹钟，dismiss 不用",
        )
    }

    @Test
    fun `导入与清空锁全集`() {
        for (c in listOf<Command>(ImportMarkdown(5, 9, 0, 5), ClearAll, ResetToDefaults)) {
            assertEquals(
                LockTarget.entries.toList(),
                TxTemplate.locksFor(c),
                "${c::class.simpleName} 是跨表批量写入，少锁任何一张表都可能在事务外被并发改",
            )
        }
    }
}
