package cumulo.core.scheduling

import cumulo.core.model.Schedule
import cumulo.core.model.ScheduleStatus
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 从 Schedule 推出"下一个实例"，并判定它要不要占一条闹钟租约。
 *
 * 纯 JVM。这里**不注册任何闹钟**——只回答"该不该注册、注册到哪个时刻"。
 */

/** 一个待触发实例。 */
data class Instance(
    val ordinal: Int,
    val dueUtcMs: Long,
)

/** "下一个实例"的结果。 */
sealed interface NextInstance {
    data class Found(val instance: Instance) : NextInstance

    /** 规则已无更多实例（不该发生日、锚点已过期）→ 不占租约。 */
    object Exhausted : NextInstance

    /** 规则非法或时区不可解析。**必须上报**，不能当成"没有实例"静默了事。 */
    data class Invalid(val reason: String) : NextInstance
}

/** 租约判定。 */
sealed interface LeaseDecision {
    data class Register(val instance: Instance, val kind: AlarmKind) : LeaseDecision

    /** 不占租约。**带理由**，便于 UI 如实显示而不是假装"已设置"。 */
    data class Skip(val reason: SkipReason) : LeaseDecision

    /** 超预算。**明确拒绝并提示**，绝不静默丢弃。 */
    data class Reject(val reason: String) : LeaseDecision
}

enum class SkipReason {
    NOT_ACTIVE,
    EXHAUSTED,
    /** 落在夏令时空档，该次被忽略（不计入 ordinal）。 */
    DST_GAP,
    /** N1：超出 7 天前瞻窗口。**不预注册远期闹钟**，靠对账重算。 */
    BEYOND_LOOKAHEAD,
}

/** 闹钟种类：精确 vs 窗口降级。 */
enum class AlarmKind { EXACT, WINDOW }

object SchedulePlanner {

    /** 前瞻 7 天。**只保证最近窗口内正确注册**，绝不预注册远期闹钟。 */
    const val ALARM_LOOKAHEAD_DAYS = 7

    /**
     * 下一个待触发实例。
     *
     * @param afterUtcMs 下界（含）。传 `now` 即"从现在起下一次"。
     * @param ordinalBase 已生成过的实例数，用于延续 `ordinal`（**永不重排**）。
     */
    fun nextInstance(
        schedule: Schedule,
        afterUtcMs: Long,
        ordinalBase: Int = 0,
    ): NextInstance {
        if (schedule.status != ScheduleStatus.ACTIVE) {
            return NextInstance.Invalid("Schedule 非 active：${schedule.status}")
        }
        val zone = runCatching { ZoneId.of(schedule.anchorTz) }.getOrNull()
            ?: return NextInstance.Invalid("无法解析时区: ${schedule.anchorTz}")
        val startLocal = runCatching { LocalDateTime.parse(schedule.startLocal) }.getOrNull()
            ?: return NextInstance.Invalid("无法解析 start_local: ${schedule.startLocal}")

        // 不重复的排期不该存在（习惯一定是重复的；不重复的走 items.due_date）。
        // 但库里可能有——比如迁移把一条旧规则退化成了全零。返回 Exhausted 而不是
        // 造一个实例：那会让一条"不重复"的习惯在同一天反复出现。
        if (schedule.repeat.isNone) return NextInstance.Exhausted

        val candidates = expandRepeat(
            spec = schedule.repeat,
            startLocal = startLocal,
            fromLocal = LocalDateTime.ofInstant(Instant.ofEpochMilli(afterUtcMs), zone),
            limit = LOOKAHEAD_CANDIDATES,
        )

        var emitted = ordinalBase      // 已产出的实例计数（gap 不计数）
        for (t in candidates) {
            val wall = resolveWall(t, zone)
            // 不存在的壁钟时刻 MUST be ignored，**且不计入 ordinal**
            if (wall is WallTime.Gap) continue
            val zdt = (wall as WallTime.Ok).zdt

            // 过期的（早于下界）不返回，但**仍占 ordinal**——它真实发生过
            val past = zdt.toInstant().toEpochMilli() < afterUtcMs
            emitted += 1
            if (past) continue

            return NextInstance.Found(
                Instance(
                    ordinal = emitted - 1,
                    dueUtcMs = zdt.toInstant().toEpochMilli(),
                )
            )
        }
        return NextInstance.Exhausted
    }

    /**
     * 判定某 Schedule 是否占用一条闹钟租约。
     *
     * 判定顺序就是语义，不能调换：
     * ① 非 active → 跳过
     * ② 规则已无更多实例 → 跳过
     * ③ 落在夏令时空档 → 跳过该次
     * ④ 超出 7 天前瞻 → 跳过（N1：不预注册远期闹钟）
     * ⑤ 否则注册；闹钟预算由 Reconcile.plan 在所有 Schedule 间统一分配
     */
    fun decideLease(
        schedule: Schedule,
        nowUtcMs: Long,
        ordinalBase: Int = 0,
        lookaheadDays: Int = ALARM_LOOKAHEAD_DAYS,
    ): LeaseDecision {
        if (schedule.status != ScheduleStatus.ACTIVE) return LeaseDecision.Skip(SkipReason.NOT_ACTIVE)

        return when (val next = nextInstance(schedule, nowUtcMs, ordinalBase)) {
            is NextInstance.Invalid -> LeaseDecision.Reject(next.reason)
            NextInstance.Exhausted -> LeaseDecision.Skip(SkipReason.EXHAUSTED)
            is NextInstance.Found -> {
                val inst = next.instance
                val zone = runCatching { ZoneId.of(schedule.anchorTz) }.getOrNull()
                    ?: return LeaseDecision.Reject("无法解析时区: ${schedule.anchorTz}")
                val dueLocal = LocalDateTime.ofInstant(Instant.ofEpochMilli(inst.dueUtcMs), zone)
                // 空档：这一次的壁钟时刻在本地不存在。单个候选被吃掉时
                // 不必退到下一个——`nextInstance` 的 limit 已经预留了余量，
                // 这里只在**全部**候选都是空档时才会走到 Exhausted。
                if (dueLocal.atZone(zone).toLocalDateTime() != dueLocal) {
                    return LeaseDecision.Skip(SkipReason.DST_GAP)
                }
                val horizon = nowUtcMs + lookaheadDays * 24L * 3600_000L
                if (inst.dueUtcMs > horizon) return LeaseDecision.Skip(SkipReason.BEYOND_LOOKAHEAD)
                LeaseDecision.Register(inst, kindOf())
            }
        }
    }

    /**
     * 闹钟种类。**恒为精确**。
     *
     * 原来的判定是"`FREQ=MINUTELY` 或 `FREQ=HOURLY` 就降级成窗口"，
     * 而新模型的最小粒度是**天**——不存在子日级重复，
     * 于是这条判定失去输入，被删成常量。
     *
     * 保留这个函数（而不是让调用点直接写 `AlarmKind.EXACT`）是因为
     * `Reconcile` 的 snooze 分支与这里必须走**同一条**判定：
     * 用户点了「稍后」，并不代表这个 Schedule 忽然获得了新的精度档位。
     * 将来若真的引入子日级重复，改这一处即可。
     */
    fun kindOf(): AlarmKind = AlarmKind.EXACT

    /**
     * 一次展开取多少个候选。
     *
     * 4 是余量而不是"要多找几个"：`nextInstance` 要跳过 DST 空档与已过期项，
     * 只取 1 个的话，第一个候选恰好落在空档就会误判成 Exhausted。
     * 2 个不够（连续两个都在空档虽罕见但可能），4 个足够且仍是常数。
     */
    private const val LOOKAHEAD_CANDIDATES = 4
}
