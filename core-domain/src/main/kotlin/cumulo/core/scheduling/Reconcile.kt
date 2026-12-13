package cumulo.core.scheduling

import cumulo.core.model.Schedule
import cumulo.core.model.ScheduleStatus
import cumulo.core.rules.Constants
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** REOPEN 重建未来闹钟并保留迟到投递；COLD 假定系统闹钟已丢失；WARM 比较变化。 */
enum class ReconcileMode { COLD, WARM, REOPEN }

data class ReminderOccurrence(val id: String, val pending: Boolean)

/** A generated occurrence keeps its identity when its time is moved within its day. */
data class DatedReminderOccurrence(val id: String, val atMs: Long, val pending: Boolean)

/** 对账动作。**都是幂等的**：同一份输入跑两次得到同一份动作表。 */
sealed interface ReconcileAction {
    /** `scheduleId = null` 表示系统锚点。 */
    data class Register(
        val scheduleId: String?,
        val occurrenceId: String,
        val atMs: Long,
        val kind: AlarmKind,
    ) : ReconcileAction

    /**
     * @param leaseId 用于把 DB 那一行标记为 `cancelled`
     * @param occurrenceId **取消 OS 侧闹钟必须靠它**——`PendingIntent` 是按
     *        occurrenceId 派生的 requestCode 建的，没有它就取消不掉
     */
    data class Cancel(val leaseId: Long, val occurrenceId: String) : ReconcileAction

    /** 一次性任务：没有 schedule、没有 occurrence 行，只有 item 自身的时刻。 */
    data class RegisterItem(
        val itemId: String,
        val atMs: Long,
        val kind: AlarmKind,
    ) : ReconcileAction

    /** 取消一次性任务的某一条租约；`schedule_id IS NULL` 可能有多行重复。 */
    data class CancelItem(val leaseId: Long, val itemId: String) : ReconcileAction

}

data class ReconcilePlan(
    val actions: List<ReconcileAction>,
    /** 最终持有闹钟位的 Schedule 数。 */
    val registered: Int,
    /**
     * 窗口内但因预算不足没占到位的数量。
     * **不静默丢失**（B104/B105）：数据行完好，有空位时由下次对账补上。
     */
    val waitingForBudget: Int,
) {
    fun isNoop(): Boolean = actions.isEmpty()
}

data class ReconcileInput(
    val schedules: List<Schedule>,
    val leases: List<AlarmLease>,
    val nowUtcMs: Long,
    val mode: ReconcileMode,
    /** 没有 `SCHEDULE_EXACT_ALARM` 时，EXACT 一律降级为 WINDOW（B111）。 */
    val canUseExact: Boolean = true,
    val lookaheadDays: Int = SchedulePlanner.ALARM_LOOKAHEAD_DAYS,
    /** scheduleId → 已生成过的实例数（ordinal 基线）。 */
    val ordinalBase: (String) -> Int = { 0 },
    /**
     * 用户已推后的实例（FR-SCH-11）。
     *
     * 它们**覆盖**该 Schedule 由规则推导出的下一次触发时刻：用户说过"稍后"，
     * 那一刻就是真正的下一次提醒时刻。若两者并存各注册一条，同一件事会响两次；
     * 若只按规则注册，用户点的「稍后」等于没点。
     */
    val snoozes: List<SnoozedLease> = emptyList(),
    /** 带日期+时刻、没有 schedule 的一次性任务。 */
    val timedItems: List<TimedItem> = emptyList(),
    /** 在执行系统注册前复用已物化实例，避免系统与数据库使用不同 ID。 */
    val occurrenceAt: (String, Long) -> ReminderOccurrence? = { _, _ -> null },
    /** One occurrence per schedule day; its persisted time overrides the repeating time. */
    val occurrenceOnDate: (String, String) -> DatedReminderOccurrence? = { _, _ -> null },
)

/**
 * 一次性任务的提醒输入。`atMs` 已按条目时区换算成 UTC。
 *
 * 它不生成 occurrence，也不进 `schedules`；闹钟租约的 `occurrence_id`
 * 固定为 `item:<itemId>`，这样通知侧可从 alarm key 反推出 item。
 */
data class TimedItem(
    val itemId: String,
    val atMs: Long,
    val localDate: String,
    val localMinute: Int,
)

/** 一次性任务在 `android_alarms.occurrence_id` 里的键。 */
object ItemAlarmIds {
    const val PREFIX = "item:"

    fun of(itemId: String): String = PREFIX + itemId

    fun itemIdOf(alarmId: String): String? =
        alarmId.removePrefix(PREFIX)
            .takeIf { alarmId.startsWith(PREFIX) && it.isNotBlank() }
}

/** 系统锚点规格。**时刻由宿主给定**，core 不发明业务时间。 */
data class AnchorSpec(val occurrenceId: String, val hour: Int, val minute: Int = 0)

/**
 * 系统锚点的 `occurrence_id`。
 *
 * ### 锚点没有 `occurrences` 行
 *
 * `occurrences.schedule_id` 是 `NOT NULL REFERENCES schedules(id)`，而锚点不属于任何
 * Schedule。所以 `SqlReconcileGateway.materializeOccurrence` 对 `scheduleId == null`
 * 直接返回——锚点只活在 `android_alarms.occurrence_id` 里。
 * 这也意味着通知侧**查库查不到目标**（`notificationTargetOf` 返回 null），
 * 锚点的分流必须发生在查库之前。
 *
 * ### 三处必须用同一个字面量
 *
 * `planAnchors` 的 `AnchorSpec`、`AlarmIntent` 的 extra、以及 `AlarmFiredReceiver`
 * 的分流分支。写错一个字面量不会报错，只会让锚点变成"唤醒后什么都不做"的死闹钟。
 */
object AnchorIds {
    /**
     * 日切补偿：到达日界时补跑 `SettlementService.settleUpToToday()`。
     *
     * 它是日切的**兜底触发源**——SDD §4.2.2 列出的正常时机（冷启动、回前台、
     * 完成打卡等）都依赖用户主动打开 App；设备整夜关机时，只有这个锚点能保证
     * 第二天开机后历史日仍被结算。
     */
    const val DAY_ROLL = "day_roll"
}

object Reconcile {

    /**
     * 生成对账动作表。
     *
     * ### B118：预算不足时按 `dueUtc` **升序**取最近的
     *
     * 50 个 Schedule 里可能有 250 个实例落在 7 天窗口内，而预算只有 200。
     * 若按列表顺序截断，谁被丢掉取决于 DB 的返回顺序——**同一份数据每次对账
     * 漏掉的提醒不一样**，用户会以为"有的提醒时灵时不灵"。
     * 必须按触发时刻升序保留最近的 N 个。
     */
    fun plan(input: ReconcileInput): ReconcilePlan {
        val actions = ArrayList<ReconcileAction>()
        val knownIds = input.schedules.map { it.id }.toSet()

        // 已持有的活跃租约（按 schedule 索引）
        val held = input.leases
            .filter { it.state == LeaseState.SCHEDULED && it.scheduleId != null }
            .associateBy { it.scheduleId!! }

        // ── 0. 「稍后」覆盖（FR-SCH-11）────────────────────────────────────
        //
        // 一个 Schedule 至多一条活跃租约（DDL 的 `uq_alarm_active_sched`），
        // 所以 snooze 不是"多注册一条"，而是**替换**该 Schedule 的候选时刻。
        // 过期与未知 Schedule 的 snooze 直接丢弃：过期的那条若还生效，
        // 会把闹钟永远钉在过去时刻，注册了也不会响，而 DB 还写着已注册。
        val snoozeBySchedule = LinkedHashMap<String, SnoozedLease>()
        for (sn in input.snoozes) {
            if (sn.scheduleId !in knownIds) continue
            if (!SnoozePolicy.isPending(sn.atMs, input.nowUtcMs)) continue
            snoozeBySchedule[sn.scheduleId] = sn
        }

        // ── 1. 遍历 Schedule，收集候选 ────────────────────────────────────
        val candidates = ArrayList<Candidate>()

        for (s in input.schedules) {
            if (s.status != ScheduleStatus.ACTIVE) {
                // 非 active：释放它可能还占着的位
                held[s.id]?.let { actions += ReconcileAction.Cancel(it.id, it.occurrenceId) }
                continue
            }

            val existing = held[s.id]
            if (input.mode != ReconcileMode.COLD && existing != null &&
                existing.atMs <= input.nowUtcMs
            ) {
                val pendingSnooze = input.snoozes.any {
                    it.scheduleId == s.id && it.occurrenceId == existing.occurrenceId &&
                        it.atMs == existing.atMs
                }
                val pendingAt = input.occurrenceAt(s.id, existing.atMs)
                val persisted = persistedOnDate(s, existing.atMs, input)
                val stillScheduled = if (persisted != null) {
                    persisted.pending && persisted.id == existing.occurrenceId && persisted.atMs == existing.atMs
                } else if (pendingAt?.pending == true && pendingAt.id == existing.occurrenceId) {
                    val next = SchedulePlanner.nextInstance(s, existing.atMs)
                    next is NextInstance.Found && next.instance.dueUtcMs == existing.atMs
                } else false
                // An unchanged, pending alarm still belongs to the OS until it fires.
                if (pendingSnooze || stillScheduled) {
                    candidates += Candidate(s, existing.occurrenceId, existing.atMs, existing.kind)
                    continue
                }
            }

            val snooze = snoozeBySchedule[s.id]
            if (snooze != null) {
                val kind = kindOf(input.canUseExact)
                candidates += Candidate(s, snooze.occurrenceId, snooze.atMs, kind, snoozed = true)
                continue
            }

            val candidate = nextCandidate(s, input)
            if (candidate != null) candidates += candidate
            else held[s.id]?.let { actions += ReconcileAction.Cancel(it.id, it.occurrenceId) }
        }

        // ── 2. 孤儿租约：Schedule 已不存在 ────────────────────────────────
        // ### B121：同一 Schedule 的 Cancel 必须归并去重
        //
        // 上面的 Skip/Reject 分支与这里的孤儿扫描**都可能对同一 Schedule 发 Cancel**
        // （例如某 Schedule 刚被删除但还有活跃租约：路径①先发一次，
        // 路径②又发一次）。AlarmManager 按 occurrenceId 取消是幂等的，不会崩，
        // 但动作表里重复的 Cancel 会让 cancelled 计数虚高、下游日志与单测断言都跟着失真。
        //
        // 做法：先把所有 Cancel 按 scheduleId 归并，只保留"第一次"的那条；
        // 注册时若该 Schedule 已发过 Cancel，就不再发第二次。
        val cancels = LinkedHashMap<String, ReconcileAction.Cancel>()
        fun addCancel(c: ReconcileAction.Cancel) {
            // 以 leaseId 去重：同一份租约只取消一次
            val key = c.leaseId.toString() + "#" + c.occurrenceId
            cancels.putIfAbsent(key, c)
        }

        for (l in input.leases) {
            if (l.state != LeaseState.SCHEDULED) continue
            if (l.scheduleId == null) continue
            if (l.scheduleId !in knownIds) addCancel(ReconcileAction.Cancel(l.id, l.occurrenceId))
        }

        // ── 3. 排序并裁剪到预算 ───────────────────────────────────────────
        //
        // B118：按触发时刻**升序**取最近的，否则同一份数据每次对账漏掉的提醒不一样。
        //
        // snooze 排在同刻的普通候选之前：预算是硬上限（`Constants.ALARM_HARD_CAP`，
        // 超了 OS 侧也注册不下），而"用户明确说过稍后"比"规则推算的下一次"更该保。
        // 被挤掉的只能是普通候选——它们由下次对账按规则补上；
        // 而一条被挤掉的 snooze 会让用户那次「稍后」静默失效。
        candidates.sortWith(
            compareBy<Candidate> { it.atMs }
                .thenBy { if (it.snoozed) 0 else 1 }
                .thenBy { it.schedule.id },
        )
        val cap = Constants.ALARM_HARD_CAP
        val keep = candidates.take(cap)
        val overflow = candidates.drop(cap)

        // 先把"溢出"与"Skip/Reject 中已有的 Cancel"收进归并表
        for (c in overflow) {
            held[c.schedule.id]?.let { addCancel(ReconcileAction.Cancel(it.id, it.occurrenceId)) }
        }
        // 归并：覆盖上面的孤儿路径结果，避免同一 Schedule 重复 Cancel
        for (a in actions) {
            if (a is ReconcileAction.Cancel) addCancel(a)
        }
        // 重新组装 actions：先放归并后的 Cancel，再放 Register
        val merged = ArrayList<ReconcileAction>()
        merged += cancels.values
        val cancelledFor = cancels.values.map { it.occurrenceId }.toSet()

        for (c in keep) {
            val existing = held[c.schedule.id]
            val keepRegistration = input.mode == ReconcileMode.WARM ||
                (input.mode == ReconcileMode.REOPEN && c.atMs <= input.nowUtcMs)
            if (keepRegistration && existing != null &&
                existing.occurrenceId == c.occurrenceId && existing.atMs == c.atMs &&
                existing.kind == c.kind
            ) {
                continue   // 幂等：没有变化就不动它（B117）
            }
            if (existing != null && existing.occurrenceId !in cancelledFor) {
                merged += ReconcileAction.Cancel(existing.id, existing.occurrenceId)
            }
            merged += ReconcileAction.Register(c.schedule.id, c.occurrenceId, c.atMs, c.kind)
        }
        // 注意：上面的 Skip/Reject/孤儿 Cancel 已被归并进 cancels.values，
        // 这里用 merged 替代原 actions 继续走后续计数逻辑
        return ReconcilePlan(
            actions = merged,
            registered = keep.size,
            waitingForBudget = overflow.size,
        )
    }

    /**
     * 一次性任务的对账。与 [plan] 分开：它们的键空间是 `item:<id>`，
     * 没有 schedule/occurrence 行，也不参与 Schedule 的 200 个预算。
     *
     * COLD 必须重注册（重启后 OS 侧闹钟已空，DB 的 scheduled 是谎言）；
     * WARM 只在时刻/种类变化时替换。`android_alarms` 对 `schedule_id IS NULL`
     * 没有唯一索引，所以历史重复行要一并取消。
     */
    fun planTimedItems(input: ReconcileInput): List<ReconcileAction> {
        val heldByItem = input.leases
            .filter { it.state == LeaseState.SCHEDULED && it.scheduleId == null }
            .mapNotNull { lease -> ItemAlarmIds.itemIdOf(lease.occurrenceId)?.let { it to lease } }
            .groupBy({ it.first }, { it.second })

        val desired = input.timedItems.associateBy { it.itemId }

        val cancels = LinkedHashMap<String, ReconcileAction.CancelItem>()
        val registers = LinkedHashMap<String, ReconcileAction.RegisterItem>()

        fun cancel(itemId: String, lease: AlarmLease) {
            cancels.putIfAbsent("${lease.id}#$itemId", ReconcileAction.CancelItem(lease.id, itemId))
        }

        fun register(item: TimedItem) {
            val kind = if (input.canUseExact) AlarmKind.EXACT else AlarmKind.WINDOW
            registers.putIfAbsent(
                item.itemId,
                ReconcileAction.RegisterItem(item.itemId, item.atMs, kind),
            )
        }

        for ((itemId, held) in heldByItem) {
            val want = desired[itemId]
            if (want == null) {
                held.forEach { cancel(itemId, it) }
                continue
            }
            if (want.atMs <= input.nowUtcMs) {
                // A scheduled window may arrive after its target time. A warm diff must
                // not cancel it while the unchanged task still awaits delivery.
                val keep = if (input.mode != ReconcileMode.COLD) {
                    held.filter { it.atMs == want.atMs }.minByOrNull { it.id }
                } else null
                held.filter { it.id != keep?.id }.forEach { cancel(itemId, it) }
                continue
            }
            val kind = if (input.canUseExact) AlarmKind.EXACT else AlarmKind.WINDOW
            if (input.mode != ReconcileMode.WARM) {
                held.forEach { cancel(itemId, it) }
                register(want)
                continue
            }
            val same = held.filter { it.atMs == want.atMs && it.kind == kind }
            if (same.isEmpty()) {
                held.forEach { cancel(itemId, it) }
                register(want)
            } else {
                val keep = same.minBy { it.id }
                held.filter { it.id != keep.id }.forEach { cancel(itemId, it) }
            }
        }
        for ((itemId, want) in desired) {
            if (itemId !in heldByItem && want.atMs > input.nowUtcMs) register(want)
        }

        return cancels.values + registers.values
    }

    /**
     * 候选闹钟：Schedule + 要注册的 occurrence + 时刻 + 种类。
     *
     * 此前这段是 `Triple<Schedule, Instance, AlarmKind>`，时刻要从
     * `instance.dueUtcMs` 里绕一道，而 occurrenceId 又要另外用
     * `occurrenceIdOf(scheduleId, instance.ordinal)` 现算——snooze 复用
     * **已存在的** occurrenceId（不新建实例），那一刻根本没有 `Instance` 可拿。
     * 摊平成这一个结构后，两条来源共用同一段后续逻辑，不会分岔。
     */
    private data class Candidate(
        val schedule: Schedule,
        val occurrenceId: String,
        val atMs: Long,
        val kind: AlarmKind,
        val snoozed: Boolean = false,
    )

    private fun nextCandidate(schedule: Schedule, input: ReconcileInput): Candidate? {
        if (schedule.repeat.isNone) return null
        var after = input.nowUtcMs
        val ordinal = input.ordinalBase(schedule.id)
        val deadline = input.nowUtcMs + input.lookaheadDays * 86_400_000L
        // The rule's time may already be past while today's moved occurrence is still future.
        val today = persistedOnDate(schedule, input.nowUtcMs, input)
        if (today?.pending == true && today.atMs in input.nowUtcMs..deadline) {
            return Candidate(schedule, today.id, today.atMs, kindOf(input.canUseExact))
        }
        while (after <= deadline) {
            val decision = SchedulePlanner.nextInstance(schedule, after, ordinal)
            if (decision !is NextInstance.Found) return null
            val instance = decision.instance
            val persisted = persistedOnDate(schedule, instance.dueUtcMs, input)
            if (persisted != null) {
                if (persisted.pending && persisted.atMs in input.nowUtcMs..deadline) {
                    return Candidate(schedule, persisted.id, persisted.atMs, kindOf(input.canUseExact))
                }
            }
            // Check the persisted time before cutting off the rule's last local day.
            if (instance.dueUtcMs > deadline) return null
            if (persisted != null) {
                // This rule day has already been generated, moved earlier, or handled.
                // Its original repeating time must never create a second occurrence.
                after = instance.dueUtcMs + 1
                continue
            }
            val existing = input.occurrenceAt(schedule.id, instance.dueUtcMs)
            if (existing != null && !existing.pending) {
                after = instance.dueUtcMs + 1
                continue
            }
            return Candidate(
                schedule,
                existing?.id ?: occurrenceIdOf(schedule.id, instance.ordinal),
                instance.dueUtcMs,
                kindOf(input.canUseExact),
            )
        }
        return null
    }

    private fun persistedOnDate(
        schedule: Schedule,
        atMs: Long,
        input: ReconcileInput,
    ): DatedReminderOccurrence? {
        val date = runCatching {
            Instant.ofEpochMilli(atMs).atZone(ZoneId.of(schedule.anchorTz)).toLocalDate().toString()
        }.getOrNull() ?: return null
        return input.occurrenceOnDate(schedule.id, date)
    }

    /** 精确闹钟降级判定（B111）。snooze 路径复用它，不另写一份。 */
    private fun kindOf(canUseExact: Boolean): AlarmKind {
        val base = SchedulePlanner.kindOf()
        return if (!canUseExact && base == AlarmKind.EXACT) AlarmKind.WINDOW else base
    }

    /** 系统锚点使用独立预算；同一时刻已登记则保持不变。 */
    fun planAnchors(
        specs: List<AnchorSpec>,
        leases: List<AlarmLease>,
        nowUtcMs: Long,
        zone: ZoneId,
        mode: ReconcileMode = ReconcileMode.WARM,
    ): List<ReconcileAction> {
        val out = ArrayList<ReconcileAction>()
        val held = leases.filter { it.scheduleId == null && it.state == LeaseState.SCHEDULED }
        for (spec in specs) {
            // ### B122：DST 重叠日的两个瞬间都注册
            // 日界 04:00 落在回拨区间内时，"较早 04:00"与"较晚 04:00"是两个不同 UTC 瞬间，
            // 只注册一个会让本日第二个实例永不触发。这里展开成多个时刻逐一注册。
            val moments = nextLocalTimesOverlap(nowUtcMs, zone, spec.hour, spec.minute)
            val existing = held.firstOrNull { it.occurrenceId == spec.occurrenceId }
            for (at in moments) {
                if (existing != null && existing.atMs == at && mode == ReconcileMode.WARM) continue
                if (existing != null) out += ReconcileAction.Cancel(existing.id, existing.occurrenceId)
                // 重叠日两个瞬间用同一 occurrenceId：第二次注册会覆盖第一次，
                // 即"较晚那次"最终生效，保证日切补偿点在两个瞬间都能被命中。
                out += ReconcileAction.Register(null, spec.occurrenceId, at, AlarmKind.WINDOW)
            }
        }
        return out
    }

    /**
     * 下一个 `hour:minute` 的 UTC 毫秒（过了今天就取明天）。
     *
     * ### B122：DST 重叠日必须取**较晚**偏移
     *
     * 秋季回拨时，壁钟 `02:30` 一天出现两次（较早一次 UTC 更早、较晚一次 UTC 更晚）。
     * 日界 day_start=04:00 落在重叠区间内时：
     * - 取较早偏移 → 该时刻对应的 UTC 瞬间更靠前，导致"本日第二个实例"
     *   （即较晚那次真实时钟走到的 04:00）**永不注册**，用户以为日切没生效。
     * - 取较晚偏移 → 两个瞬间都被覆盖到：较早那次负责"第一次到达 04:00"，
     *   较晚那次负责"时钟回拨后再次到达 04:00"。
     *
     * 实现方式：若目标时刻处于重叠区间，显式用 `withLaterOffsetAtOverlap`
     * 取较晚偏移；并把两次（较早 + 较晚）都作为待注册时刻返回，
     * 由调用方逐一注册，避免静默丢失。
     */
    fun nextLocalTime(nowUtcMs: Long, zone: ZoneId, hour: Int, minute: Int): Long {
        val now = java.time.ZonedDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(nowUtcMs), zone)
        var t = now.with(LocalTime.of(hour, minute))
        if (t.toInstant().toEpochMilli() <= nowUtcMs) t = t.plusDays(1)
        // 重叠日取较晚偏移，保证本日第二个实例能被注册到
        if (zone.rules.isValidOffset(t.toLocalDateTime(), t.offset).not() ||
            zone.rules.getValidOffsets(t.toLocalDateTime()).size > 1
        ) {
            t = t.withLaterOffsetAtOverlap()
        }
        return t.toInstant().toEpochMilli()
    }

    /**
     * 返回目标壁钟时刻在重叠日对应的**两个** UTC 瞬间。
     * 非重叠日只返回单元素列表。
     *
     * 供 `planAnchors` 在 DST 重叠日逐一注册，避免只注册一次导致第二个实例丢失。
     */
    fun nextLocalTimesOverlap(nowUtcMs: Long, zone: ZoneId, hour: Int, minute: Int): List<Long> {
        val now = java.time.ZonedDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(nowUtcMs), zone)
        var t = now.with(LocalTime.of(hour, minute))
        if (t.toInstant().toEpochMilli() <= nowUtcMs) t = t.plusDays(1)
        val offsets = zone.rules.getValidOffsets(t.toLocalDateTime())
        if (offsets.size <= 1) return listOf(t.toInstant().toEpochMilli())
        return offsets.map {
            java.time.ZonedDateTime.of(t.toLocalDateTime(), it).toInstant().toEpochMilli()
        }
    }

    /** `item_id + occurrence_key`（SDD §5.5.1 的对账幂等键）。 */
    fun occurrenceIdOf(scheduleId: String, ordinal: Int): String = "$scheduleId#$ordinal"

}

