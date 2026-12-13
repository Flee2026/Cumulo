package cumulo.core.scheduling

/**
 * FR-SCH-11：稍后提醒（snooze）的领域规则与对账输入。
 *
 * ### 为什么单独成文件
 *
 * snooze 此前散在三处、各说一半：
 *  - `Command.SnoozeOccurrence` 说「要推后」，但**没有写入方**；
 *  - `NotificationActions.SNOOZE` 说「要有这个按钮」，但**没有 PendingIntent**；
 *  - `occurrences.snooze_until_utc` 这一列**谁也不读**。
 *
 * 结果是这条链路从命令到闹钟全程断开：用户点「稍后」什么都不会发生，
 * 而 DB 与日志都显示正常。这里把「推后到什么时候」和「推后了要注册什么闹钟」
 * 收在一处，让缺口无法再靠三处各写一半来掩盖。
 *
 * ### 三条语义边界
 *
 * 1. **不新建 Occurrence**，只改 `snooze_until_utc`。新建一个实例会让
 *    `UNIQUE(schedule_id, ordinal)` 需要新 ordinal，于是"同一件事"在
 *    `occurrences` 里出现两行，日结会把其中一行判 missed——用户明明
 *    已经说了"稍后"，第二天却看到一条凭空出现的失败。
 * 2. **不写事件**。稍后不是一次行为事实，没有幂等键可算；
 *    重复推后由 `UPDATE ... WHERE status IN (...)` 自身幂等。
 * 3. **实例仍是待办**。这与「跳过」相反：跳过是终态（`dismissed`），
 *    稍后只是把提醒往后挪，义务还在。
 */
object SnoozePolicy {

    /**
     * 通知按钮使用的档位。B134 定案：「稍后」是**单个**按钮，档位由前台 Picker 提供。
     *
     * 前台 Picker 尚未实现，因此按钮必须带一个**明确的**默认档位，
     * 而不是让它静默失效。这里取 10 分钟——足够离开去做别的事，
     * 又不至于让一个"我等下再说"的意图拖到明天。
     */
    const val NOTIFICATION_DEFAULT_OFFSET_MINUTES = 10

    /**
     * 最短推后时长。
     *
     * 用户在通知刚弹出的一瞬点「稍后」，若偏移是 0 就等于**立刻再响一次**——
     * 表现为"点一下稍后，它又响"，比不提供该按钮更糟。
     */
    const val MIN_OFFSET_MINUTES = 1

    /** 最长推后时长。超过一天就不再是"稍后"，那是"改期"，属于计划页的动作。 */
    const val MAX_OFFSET_MINUTES = 24 * 60

    /**
     * 由偏移算目标时刻，并把越界值夹回合法区间。
     *
     * 夹回而不是报错：调用方是通知按钮与端外 Intent，参数可能来自
     * 旧版本 Intent 或被改过的 extras。让一条提醒因为一个越界数字
     * 而彻底不响，比给它一个略偏的时刻糟糕得多。
     *
     * @return 目标 UTC 毫秒，恒晚于 `nowUtcMs`。
     */
    fun untilUtc(nowUtcMs: Long, offsetMinutes: Int): Long {
        val safe = offsetMinutes.coerceIn(MIN_OFFSET_MINUTES, MAX_OFFSET_MINUTES)
        return nowUtcMs + safe * 60_000L
    }

    /**
     * 对账时该实例是否应该按「稍后」的时刻重新注册。
     *
     * 已过期的 snooze 一律作废、交回规则推导：否则一次 10 分钟前的稍后
     * 会把闹钟永远钉在一个过去时刻上，`atMs <= now` 的闹钟注册了也不会响，
     * 而 DB 里还写着"已注册"——又一处静默失真。
     */
    fun isPending(snoozeAtUtcMs: Long, nowUtcMs: Long): Boolean = snoozeAtUtcMs > nowUtcMs
}

/**
 * 一条待重新注册的「稍后」租约。
 *
 * @param occurrenceId 已被推后的实例。**沿用原 id**，不新建——
 *   见文件头第 1 条语义边界。
 */
data class SnoozedLease(
    val scheduleId: String,
    val occurrenceId: String,
    /** 再次提醒的 UTC 毫秒，即 `occurrences.snooze_until_utc`。 */
    val atMs: Long,
)