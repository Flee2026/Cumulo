package cumulo.core.scheduling

import cumulo.core.model.Schedule
import cumulo.core.model.ScheduleStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * T29：启动对账（TC-048 / TC-049 / TC-167 / NFR-REL-01）。
 */
class ReconcileTest {

    private companion object {
        val SH = ZoneId.of("Asia/Shanghai")
        val NOW = LocalDateTime.of(2027, 9, 20, 0, 0).atZone(SH).toInstant().toEpochMilli()

        fun sched(
            id: String,
            repeat: RepeatSpec = RepeatSpec.daily(),
            startLocal: String = "2027-09-01T09:00",
            tz: String = "Asia/Shanghai",
        ) = Schedule(
            id = id, itemId = "i_$id", startLocal = startLocal, anchorTz = tz, repeat = repeat,
        )

        fun lease(scheduleId: String?, occurrenceId: String, atMs: Long, id: Long = 1) =
            AlarmLease(id = id, scheduleId = scheduleId, occurrenceId = occurrenceId,
                atMs = atMs, kind = AlarmKind.EXACT)

        fun Registers(plan: ReconcilePlan) =
            plan.actions.filterIsInstance<ReconcileAction.Register>()
    }

    // ── B117：COLD 与 WARM 的根本差别 ───────────────────────────────────────
    @Test
    fun `NFR-REL-01 重启后 DB 说 scheduled 也要重注册`() {
        val s = sched("s1")
        val dbSaysScheduled = listOf(lease("s1", "s1#0", NOW + 3600_000))
        val input = ReconcileInput(
            schedules = listOf(s), leases = dbSaysScheduled,
            nowUtcMs = NOW, mode = ReconcileMode.COLD,
        )
        val plan = Reconcile.plan(input)
        assertTrue(Registers(plan).any { it.scheduleId == "s1" },
            "重启后 OS 侧闹钟已清空，DB 的 state='scheduled' 是谎言——必须重注册")
    }

    @Test
    fun `WARM 模式下没有变化就不动`() {
        val s = sched("s1")
        val at = LocalDateTime.of(2027, 9, 20, 9, 0).atZone(SH).toInstant().toEpochMilli()
        val existing = listOf(lease("s1", "s1#19", at))
        val input = ReconcileInput(
            schedules = listOf(s), leases = existing,
            nowUtcMs = NOW, mode = ReconcileMode.WARM,
            ordinalBase = { 19 },   // 09-01 起算，09-20 是第 20 个实例（0 基 ordinal=19）
        )
        assertTrue(Reconcile.plan(input).isNoop(), "幂等：同一份输入再跑一次不产生动作")
    }

    @Test
    fun `首次注册复用界面已物化的待处理实例`() {
        val s = sched("s1", startLocal = "2027-09-20T09:00:25")
        val at = NOW + 9 * 3_600_000L + 25_000L
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(s), leases = emptyList(), nowUtcMs = NOW,
            mode = ReconcileMode.WARM, ordinalBase = { 1 },
            occurrenceAt = { scheduleId, atMs ->
                assertEquals("s1", scheduleId)
                assertEquals(at, atMs)
                ReminderOccurrence("s1#0", pending = true)
            },
        ))
        assertEquals("s1#0", Registers(plan).single().occurrenceId)
        assertEquals(at, Registers(plan).single().atMs)
    }

    @Test
    fun `重复对账保留待处理实例ID和已登记闹钟`() {
        val s = sched("s1", startLocal = "2027-09-20T09:00:25")
        val at = NOW + 9 * 3_600_000L + 25_000L
        val input = ReconcileInput(
            schedules = listOf(s), leases = listOf(lease("s1", "s1#0", at)),
            nowUtcMs = NOW, mode = ReconcileMode.WARM, ordinalBase = { 1 },
            occurrenceAt = { _, _ -> ReminderOccurrence("s1#0", pending = true) },
        )
        assertTrue(Reconcile.plan(input).isNoop())
        val cold = Reconcile.plan(input.copy(mode = ReconcileMode.COLD))
        assertEquals(listOf("s1#0"), Registers(cold).map { it.occurrenceId })
        val reopen = Reconcile.plan(input.copy(mode = ReconcileMode.REOPEN))
        assertEquals(listOf("s1#0"), Registers(reopen).map { it.occurrenceId })
        assertTrue(reopen.actions.any { it is ReconcileAction.Cancel })
    }

    @Test
    fun `已生成的明天实例不会跳过尚未生成的今天规则候选`() {
        val at = NOW + 9 * 3_600_000L
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(sched("s1", startLocal = "2027-09-20T09:00")),
            leases = emptyList(), nowUtcMs = NOW, mode = ReconcileMode.WARM,
            ordinalBase = { 1 },
            occurrenceOnDate = { _, date ->
                if (date == "2027-09-21") DatedReminderOccurrence("s1#0", at + 86_400_000L, true) else null
            },
        ))
        assertEquals(at, Registers(plan).single().atMs)
        assertEquals("s1#1", Registers(plan).single().occurrenceId)
    }

    @Test
    fun `规则时刻已过但移动后仍未来的实例照常提醒`() {
        val original = NOW + 9 * 3_600_000L
        val moved = original + 5 * 60_000L
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(sched("s1", startLocal = "2027-09-20T09:00")),
            leases = listOf(lease("s1", "s1#0", original)),
            nowUtcMs = original + 60_000L, mode = ReconcileMode.WARM,
            ordinalBase = { 1 },
            occurrenceOnDate = { _, date ->
                if (date == "2027-09-20") DatedReminderOccurrence("s1#0", moved, true) else null
            },
        ))
        val reminder = Registers(plan).single()
        assertEquals("s1#0", reminder.occurrenceId)
        assertEquals(moved, reminder.atMs)
        assertTrue(plan.actions.any { it is ReconcileAction.Cancel })
    }

    @Test
    fun `移动实例的逾期窗口租约保留直到实际投递而冷启动寻找下一天`() {
        val original = NOW + 9 * 3_600_000L
        val moved = original - 5 * 60_000L
        val input = ReconcileInput(
            schedules = listOf(sched("s1", startLocal = "2027-09-20T09:00")),
            leases = listOf(lease("s1", "s1#0", moved).copy(kind = AlarmKind.WINDOW)),
            nowUtcMs = moved + 60_000L, mode = ReconcileMode.WARM,
            ordinalBase = { 1 },
            occurrenceOnDate = { _, date ->
                if (date == "2027-09-20") DatedReminderOccurrence("s1#0", moved, true) else null
            },
        )
        assertTrue(Reconcile.plan(input).isNoop())
        assertTrue(Reconcile.plan(input.copy(mode = ReconcileMode.REOPEN)).isNoop())
        assertEquals(original + 86_400_000L, Registers(Reconcile.plan(input.copy(mode = ReconcileMode.COLD))).single().atMs)
    }

    @Test
    fun `已物化实例不能让不重复的脏排期重新获得提醒`() {
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(sched("s1", repeat = RepeatSpec.NONE)),
            leases = emptyList(), nowUtcMs = NOW, mode = ReconcileMode.WARM,
            occurrenceOnDate = { _, _ -> DatedReminderOccurrence("s1#0", NOW + 1000L, true) },
        ))
        assertTrue(Registers(plan).isEmpty())
    }

    @Test
    fun `前瞻窗口边界按移动后实际时刻裁剪`() {
        val now = NOW + 8 * 3_600_000L
        val moved = NOW + 7 * 86_400_000L + 7 * 3_600_000L
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(sched("s1", repeat = RepeatSpec(days = 7), startLocal = "2027-09-20T09:00")),
            leases = emptyList(), nowUtcMs = now, mode = ReconcileMode.WARM,
            ordinalBase = { 2 },
            occurrenceOnDate = { _, date -> when (date) {
                "2027-09-20" -> DatedReminderOccurrence("s1#0", NOW + 9 * 3_600_000L, false)
                "2027-09-27" -> DatedReminderOccurrence("s1#1", moved, true)
                else -> null
            } },
        ))
        assertEquals(moved, Registers(plan).single().atMs)
        assertEquals("s1#1", Registers(plan).single().occurrenceId)
    }

    @Test
    fun `WARM 不提前取消已到时但仍待投递的习惯窗口闹钟`() {
        val at = NOW + 9 * 3_600_000L
        val pending = lease("s1", "s1#0", at).copy(kind = AlarmKind.WINDOW)
        val input = ReconcileInput(
            schedules = listOf(sched("s1", startLocal = "2027-09-20T09:00")),
            leases = listOf(pending), nowUtcMs = at + 180_000L,
            mode = ReconcileMode.WARM, ordinalBase = { 1 },
            occurrenceAt = { _, due ->
                if (due == at) ReminderOccurrence("s1#0", pending = true) else null
            },
        )
        assertTrue(Reconcile.plan(input).isNoop())
        assertTrue(Reconcile.plan(input.copy(mode = ReconcileMode.REOPEN)).isNoop())
        val next = Registers(Reconcile.plan(input.copy(mode = ReconcileMode.COLD))).single()
        assertEquals(at + 86_400_000L, next.atMs)
    }

    @Test
    fun `待投递实例的排期改时刻后仍替换旧闹钟`() {
        val oldAt = NOW + 9 * 3_600_000L
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(sched("s1", startLocal = "2027-09-20T10:00")),
            leases = listOf(lease("s1", "s1#0", oldAt)),
            nowUtcMs = oldAt + 180_000L, mode = ReconcileMode.WARM,
            ordinalBase = { 1 },
            occurrenceAt = { _, due ->
                if (due == oldAt) ReminderOccurrence("s1#0", pending = true) else null
            },
        ))
        assertEquals(NOW + 10 * 3_600_000L, Registers(plan).single().atMs)
        assertTrue(plan.actions.any { it is ReconcileAction.Cancel })
    }

    @Test
    fun `已完成实例释放旧租约并寻找下一次而不复活`() {
        val at = NOW + 9 * 3_600_000L
        val input = ReconcileInput(
            schedules = listOf(sched("s1", startLocal = "2027-09-20T09:00")),
            leases = listOf(lease("s1", "s1#0", at)), nowUtcMs = NOW,
            mode = ReconcileMode.WARM, ordinalBase = { 1 },
            occurrenceAt = { _, due ->
                if (due == at) ReminderOccurrence("s1#0", pending = false) else null
            },
        )
        for (mode in ReconcileMode.entries) {
            val plan = Reconcile.plan(input.copy(mode = mode))
            assertTrue(plan.actions.any { it is ReconcileAction.Cancel && it.occurrenceId == "s1#0" })
            val next = Registers(plan).single()
            assertTrue(next.occurrenceId != "s1#0")
            assertEquals(at + 86_400_000L, next.atMs)
        }
    }

    @Test
    fun `WARM 模式下实例变了才替换`() {
        val s = sched("s1")
        val stale = listOf(lease("s1", "s1#18", NOW - 86400_000))
        val plan = Reconcile.plan(
            ReconcileInput(listOf(s), stale, NOW, ReconcileMode.WARM, ordinalBase = { 19 }))
        val regs = Registers(plan)
        assertTrue(regs.size == 1 && regs[0].occurrenceId == "s1#19")
        assertTrue(plan.actions.any { it is ReconcileAction.Cancel },
            "N4：先取消旧的再注册新的")
    }

    @Test
    fun `COLD 模式跑两次结果相同（动作表幂等）`() {
        val ss = (0 until 5).map { sched("s$it") }
        val a = Reconcile.plan(ReconcileInput(ss, emptyList(), NOW, ReconcileMode.COLD))
        val b = Reconcile.plan(ReconcileInput(ss, emptyList(), NOW, ReconcileMode.COLD))
        assertEquals(a.actions, b.actions, "对账必须可重复执行，多次执行无害")
    }

    // ── B118：预算不足按 dueUtc 升序保留最近的 ──────────────────────────────
    @Test
    fun `B118 超预算时丢最远的那个`() {
        val ss = (0..200).map { i ->
            val h = 8 + i / 60
            val m = i % 60
            sched("s$i", startLocal = "2027-09-01T%02d:%02d".format(h, m))
        }
        val plan = Reconcile.plan(ReconcileInput(ss, emptyList(), NOW, ReconcileMode.COLD))
        assertEquals(200, plan.registered)
        assertEquals(1, plan.waitingForBudget)
        val regs = Registers(plan)
        assertTrue(regs.none { it.scheduleId == "s200" },
            "s200 触发最晚（11:20）→ 应是被丢弃的那个")
        // 保留下来的必须是按时刻升序的前 200 个
        val times = regs.map { it.atMs }
        assertEquals(times.sorted(), times, "按 dueUtc 升序取最近的 N 个")
    }

    // ── 孤儿租约与终态 ──────────────────────────────────────────────────────
    @Test
    fun `孤儿租约被取消`() {
        val orphan = listOf(lease("gone", "gone#0", NOW + 1000, id = 77))
        val plan = Reconcile.plan(
            ReconcileInput(listOf(sched("s1")), orphan, NOW, ReconcileMode.WARM))
        assertTrue(plan.actions.any { it is ReconcileAction.Cancel && it.leaseId == 77L
            && it.occurrenceId == "gone#0" },
            "Schedule 已不存在的租约必须释放，否则永远占着一个位")
    }

    @Test
    fun `重复规则为空时跳过并释放租约`() {
        // `finished` 与 `COUNT`/`UNTIL` 一起删除了——新模型没有"做几次为止"，
        // 所以规则耗尽**不**对应任何状态迁移，它只是"不再产生实例"，
        // 而对账该做的是释放可能占着的闹钟位。
        val s = sched("s1", repeat = RepeatSpec.NONE, startLocal = "2027-09-01T09:00")
        val input = ReconcileInput(
            schedules = listOf(s),
            leases = listOf(lease("s1", "s1#0", NOW)),
            nowUtcMs = NOW,
            mode = ReconcileMode.WARM,
            ordinalBase = { 2 },
        )
        val plan = Reconcile.plan(input)
        assertTrue(
            plan.actions.any { it is ReconcileAction.Cancel && it.occurrenceId == "s1#0" },
            "规则为空的 Schedule 必须释放它可能还占着的位，否则永远占着一个位",
        )
        assertEquals(0, plan.registered)
    }

    @Test
    fun `非 active 的 Schedule 不注册`() {
        val cancelled = sched("s1").copy(status = ScheduleStatus.CANCELLED)
        val plan = Reconcile.plan(
            ReconcileInput(listOf(cancelled), emptyList(), NOW, ReconcileMode.COLD))
        assertTrue(Registers(plan).isEmpty(), "cancelled 无回边，重启后不复活")
    }

    // ── B111：没有精确权限时降级 ────────────────────────────────────────────
    @Test
    fun `B111 没有精确权限时 EXACT 降级为 WINDOW`() {
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(sched("s1")), leases = emptyList(),
            nowUtcMs = NOW, mode = ReconcileMode.COLD, canUseExact = false))
        val reg = Registers(plan).single()
        assertEquals(AlarmKind.WINDOW, reg.kind)
    }

    @Test
    fun `有精确权限时走 EXACT`() {
        val plan = Reconcile.plan(ReconcileInput(
            schedules = listOf(sched("s1")), leases = emptyList(),
            nowUtcMs = NOW, mode = ReconcileMode.COLD, canUseExact = true))
        assertEquals(AlarmKind.EXACT, Registers(plan).single().kind)
    }

    // ── B116：改时区后 UTC 重算 ─────────────────────────────────────────────
    @Test
    fun `TC-049 改时区后对账得到的时刻不同，壁钟不变`() {
        val inSh = sched("s1", tz = "Asia/Shanghai")
        val inNy = sched("s1", tz = "America/New_York")
        val a = Registers(Reconcile.plan(
            ReconcileInput(listOf(inSh), emptyList(), NOW, ReconcileMode.COLD))).single()
        val b = Registers(Reconcile.plan(
            ReconcileInput(listOf(inNy), emptyList(), NOW, ReconcileMode.COLD))).single()
        assertTrue(a.atMs != b.atMs, "UTC 每次重算（FR-SCH-04）")
        assertEquals("2027-09-20 09:00", displayOf(a.atMs, SH))
        assertEquals("2027-09-20 09:00", displayOf(b.atMs, ZoneId.of("America/New_York")),
            "壁钟 09:00 保持不变")
    }

    private fun displayOf(ms: Long, zone: ZoneId): String =
        java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone)
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

    // ── 系统锚点 ────────────────────────────────────────────────────────────
    @Test
    fun `B120 锚点缺失才补，已有则不动`() {
        val specs = listOf(AnchorSpec("day_start", 4), AnchorSpec("day_end", 22))
        val first = Reconcile.planAnchors(specs, emptyList(), NOW, SH)
        assertEquals(2, first.size)

        val held = first.filterIsInstance<ReconcileAction.Register>().map {
            lease(null, it.occurrenceId, it.atMs)
        }
        val second = Reconcile.planAnchors(specs, held, NOW, SH)
        assertTrue(second.isEmpty(), "锚点时刻每天固定，没必要每次重设")
        val reopened = Reconcile.planAnchors(specs, held, NOW, SH, ReconcileMode.REOPEN)
        assertEquals(2, reopened.filterIsInstance<ReconcileAction.Register>().size)
    }

    @Test
    fun `B120 锚点取下一个时刻，过了就取明天`() {
        val at = Reconcile.nextLocalTime(NOW, SH, 4, 0)
        val expected = LocalDateTime.of(2027, 9, 20, 4, 0).atZone(SH).toInstant().toEpochMilli()
        assertEquals(expected, at)

        // 已经是当天 05:00 了 → 04:00 取明天
        val after = LocalDateTime.of(2027, 9, 20, 5, 0).atZone(SH).toInstant().toEpochMilli()
        assertEquals(
            LocalDateTime.of(2027, 9, 21, 4, 0).atZone(SH).toInstant().toEpochMilli(),
            Reconcile.nextLocalTime(after, SH, 4, 0))
    }

    @Test
    fun `occurrenceId 由 schedule 与 ordinal 决定`() {
        assertEquals("s1#19", Reconcile.occurrenceIdOf("s1", 19))
    }

    @Test
    fun `星期选择器生效`() {
        // 2027-09-19 是周日、09-20 是周一、09-21 是周二。
        // 只选周一三五 → 下一次必须是 09-24（周五）而不是 09-20。
        val s = sched(
            "s1",
            repeat = RepeatSpec(weekdays = setOf(
                java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.FRIDAY,
            )),
            startLocal = "2027-09-19T09:00",
        )
        val reg = Registers(Reconcile.plan(
            ReconcileInput(listOf(s), emptyList(), NOW, ReconcileMode.COLD))).single()
        assertEquals("2027-09-20 09:00", displayOf(reg.atMs, SH), "锚点当天是周日，下一次应是周一")
    }
}
