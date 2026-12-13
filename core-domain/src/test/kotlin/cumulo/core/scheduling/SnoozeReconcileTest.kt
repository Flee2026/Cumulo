package cumulo.core.scheduling

import cumulo.core.model.Schedule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * FR-SCH-11：稍后提醒的完整对账语义。
 *
 * ### 为什么这组测试必须存在
 *
 * `SnoozeOccurrence` 曾经**没有写入方**、通知**没有这个按钮**、
 * `snooze_until_utc` 这一列**谁也不读**。三处各自"看起来完成了"，
 * 合起来是一条断路——用户点「稍后」什么都不会发生，而没有任何一层会报错。
 *
 * 补齐链路后最容易出的下一个错是**两头都做了**：
 * snooze 的时刻和规则推导的时刻各注册一条闹钟，同一件事响两次；
 * 或者预算裁剪时把用户明确要求的那条挤掉，「稍后」静默失效。
 * 下面每条用例各自盯住其中一个失效形态。
 */
class SnoozeReconcileTest {

    private companion object {
        val SH = ZoneId.of("Asia/Shanghai")
        val NOW = LocalDateTime.of(2027, 9, 20, 0, 0).atZone(SH).toInstant().toEpochMilli()

        /** 每日 09:00 的 Schedule；`startLocal` 09-01 起，NOW 当天的下一次是 09-20 09:00。 */
        fun daily(id: String) = Schedule(
            id = id, itemId = "i_$id",
            startLocal = "2027-09-01T09:00", anchorTz = "Asia/Shanghai",
            repeat = RepeatSpec.daily(),
        )

        fun lease(scheduleId: String, occurrenceId: String, atMs: Long, id: Long = 1) =
            AlarmLease(
                id = id, scheduleId = scheduleId, occurrenceId = occurrenceId,
                atMs = atMs, kind = AlarmKind.EXACT,
            )

        fun Registers(plan: ReconcilePlan) =
            plan.actions.filterIsInstance<ReconcileAction.Register>()

        fun snooze(scheduleId: String, occurrenceId: String, atMs: Long) =
            SnoozedLease(scheduleId, occurrenceId, atMs)
    }

    @Test
    fun `稍后覆盖规则推导出的时刻，而不是多注册一条`() {
        val s = daily("s1")
        val until = NOW + 10 * 60_000
        val plan = Reconcile.plan(
            ReconcileInput(
                schedules = listOf(s), leases = emptyList(), nowUtcMs = NOW,
                mode = ReconcileMode.COLD, ordinalBase = { 19 },
                snoozes = listOf(snooze("s1", "s1#19", until)),
            ),
        )
        val regs = Registers(plan)
        assertEquals(1, regs.size, "一个 Schedule 至多一条活跃租约，snooze 是替换不是新增")
        assertEquals(until, regs[0].atMs, "注册的必须是用户说的那个时刻")
        assertEquals("s1#19", regs[0].occurrenceId, "沿用原实例 id：不新建 Occurrence")
    }

    @Test
    fun `已过期的稍后交回规则推导`() {
        val s = daily("s1")
        val ruleDue = LocalDateTime.of(2027, 9, 20, 9, 0).atZone(SH).toInstant().toEpochMilli()
        val plan = Reconcile.plan(
            ReconcileInput(
                schedules = listOf(s), leases = emptyList(), nowUtcMs = NOW,
                mode = ReconcileMode.COLD, ordinalBase = { 19 },
                // 昨天那次稍后，今天已经响过了
                snoozes = listOf(snooze("s1", "s1#18", NOW - 3_600_000)),
            ),
        )
        val regs = Registers(plan)
        assertEquals(1, regs.size)
        assertEquals("s1#19", regs[0].occurrenceId)
        assertEquals(ruleDue, regs[0].atMs,
            "过期的 snooze 若还生效，会把闹钟永远钉在过去时刻：注册了也不会响，而 DB 写着已注册")
    }

    @Test
    fun `Schedule 已不存在时的稍后不产生任何动作`() {
        val plan = Reconcile.plan(
            ReconcileInput(
                schedules = emptyList(), leases = emptyList(), nowUtcMs = NOW,
                mode = ReconcileMode.COLD,
                snoozes = listOf(snooze("gone", "gone#0", NOW + 60_000)),
            ),
        )
        assertTrue(plan.isNoop(), "条目被级联删除后，它的稍后也不该再注册闹钟")
    }

    @Test
    fun `稍后与原有租约不同则替换，同则不动`() {
        val s = daily("s1")
        val until = NOW + 10 * 60_000
        val occ = "s1#19"

        // 旧闹钟还停在规则时刻上 → 必须先取消再注册到新时刻
        val ruleDue = LocalDateTime.of(2027, 9, 20, 9, 0).atZone(SH).toInstant().toEpochMilli()
        val changed = Reconcile.plan(
            ReconcileInput(
                schedules = listOf(s), leases = listOf(lease("s1", occ, ruleDue)),
                nowUtcMs = NOW, mode = ReconcileMode.WARM, ordinalBase = { 19 },
                snoozes = listOf(snooze("s1", occ, until)),
            ),
        )
        val regs = Registers(changed)
        assertEquals(1, regs.size)
        assertEquals(until, regs[0].atMs)
        assertTrue(
            changed.actions.any { it is ReconcileAction.Cancel },
            "N4：同一 Schedule 的旧租约必须先取消，否则两条闹钟并存",
        )

        // 已经注册在稍后时刻上 → 幂等，不产生任何动作
        val unchanged = Reconcile.plan(
            ReconcileInput(
                schedules = listOf(s), leases = listOf(lease("s1", occ, until)),
                nowUtcMs = NOW, mode = ReconcileMode.WARM, ordinalBase = { 19 },
                snoozes = listOf(snooze("s1", occ, until)),
            ),
        )
        assertTrue(unchanged.isNoop(), "同一份输入再跑一次不应反复重注册")
    }

    @Test
    fun `稍后推后这一次而不是重新开始排期`() {
        // 用户点过「稍后」时，稍后推后的是**这一次**提醒。
        // 规则本身仍照常继续（没有 COUNT/UNTIL 把它掐断），
        // 所以它占用的是 snooze 给的那个时刻，ordinal 不前进。
        val s = Schedule(
            id = "s1", itemId = "i_s1",
            startLocal = "2027-09-01T09:00", anchorTz = "Asia/Shanghai",
            repeat = RepeatSpec.daily(),
        )
        val plan = Reconcile.plan(
            ReconcileInput(
                schedules = listOf(s), leases = emptyList(), nowUtcMs = NOW,
                mode = ReconcileMode.COLD, ordinalBase = { 1 },
                snoozes = listOf(snooze("s1", "s1#0", NOW + 10 * 60_000)),
            ),
        )
        val regs = Registers(plan)
        assertEquals(1, regs.size)
        assertEquals("s1#0", regs[0].occurrenceId)
    }

    @Test
    fun `同刻竞争时稍后优先占位`() {
        // 预算已满，且被挤掉的恰好是用户明确要求的那条 —— 那就是「稍后」静默失效。
        // `Constants.ALARM_HARD_CAP` 是硬上限，超了 OS 侧也注册不下，
        // 所以排序必须让 snooze 赢下同刻的平局。
        val cap = cumulo.core.rules.Constants.ALARM_HARD_CAP
        val schedules = (0 until cap).map { daily("s$it") }
        val victim = "s${cap - 1}"
        val until = NOW + 10 * 60_000

        val plan = Reconcile.plan(
            ReconcileInput(
                schedules = schedules, leases = emptyList(), nowUtcMs = NOW,
                mode = ReconcileMode.COLD,
                ordinalBase = { 0 },
                snoozes = listOf(snooze(victim, "$victim#0", until)),
            ),
        )
        val regs = Registers(plan)
        assertTrue(regs.size <= cap, "不得越过硬上限")
        assertTrue(regs.any { it.scheduleId == victim && it.atMs == until },
            "预算竞争时用户明确要求的稍后必须保下来")
    }

    @Test
    fun `稍后不改变闹钟种类`() {
        // FR-SCH-13 仍然成立，只是不再能靠"分钟级重复"这个输入触发：
        // 最小粒度是天，子日级重复已删。剩下的触发条件是"设备没有精确闹钟权限"。
        val s = Schedule(
            id = "s1", itemId = "i_s1",
            startLocal = "2027-09-20T08:00", anchorTz = "Asia/Shanghai",
            repeat = RepeatSpec.daily(),
        )
        val plan = Reconcile.plan(
            ReconcileInput(
                schedules = listOf(s), leases = emptyList(), nowUtcMs = NOW,
                mode = ReconcileMode.COLD, ordinalBase = { 8 },
                snoozes = listOf(snooze("s1", "s1#8", NOW + 10 * 60_000)),
            ),
        )
        assertEquals(AlarmKind.EXACT, Registers(plan).single().kind,
            "有精确闹钟权限时，稍后不改种类")
    }

    @Test
    fun `缺精确闹钟权限时稍后同样降级为窗口`() {
        val plan = Reconcile.plan(
            ReconcileInput(
                schedules = listOf(daily("s1")), leases = emptyList(), nowUtcMs = NOW,
                mode = ReconcileMode.COLD, ordinalBase = { 19 }, canUseExact = false,
                snoozes = listOf(snooze("s1", "s1#19", NOW + 10 * 60_000)),
            ),
        )
        assertEquals(AlarmKind.WINDOW, Registers(plan).single().kind, "B111 对 snooze 同样成立")
    }

    // ── 规则本身 ────────────────────────────────────────────────────────────

    @Test
    fun `偏移为 0 或负数时不产生立刻再响`() {
        val soon = SnoozePolicy.untilUtc(NOW, 0)
        assertTrue(soon > NOW, "偏移 0 会让提醒立刻再响一次，比没有这个按钮更糟")
        assertTrue(SnoozePolicy.untilUtc(NOW, -5) > NOW, "负数偏移同样被夹回合法区间")
    }

    @Test
    fun `越界偏移被夹回而不是让提醒彻底不响`() {
        assertEquals(
            NOW + SnoozePolicy.MAX_OFFSET_MINUTES * 60_000L,
            SnoozePolicy.untilUtc(NOW, Int.MAX_VALUE),
            "超过一天就不再是「稍后」，但夹回比报错好：一条提醒不该因为一个越界数字而不响",
        )
    }

    @Test
    fun `已到点的稍后不再有效`() {
        assertTrue(SnoozePolicy.isPending(NOW + 1, NOW))
        assertFalse(SnoozePolicy.isPending(NOW, NOW))
        assertFalse(SnoozePolicy.isPending(NOW - 1, NOW))
    }

    @Test
    fun `通知默认档位是一个明确的正数，不是 0`() {
        assertTrue(SnoozePolicy.NOTIFICATION_DEFAULT_OFFSET_MINUTES > 0)
        assertTrue(
            SnoozePolicy.NOTIFICATION_DEFAULT_OFFSET_MINUTES >= SnoozePolicy.MIN_OFFSET_MINUTES,
        )
    }
}