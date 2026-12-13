package cumulo.core.scheduling

import cumulo.core.model.Schedule

/**
 * 对账所需的持久化读写契约。
 *
 * ### 契约在 core，实现在 data
 *
 * 实现必须读写数据库，只能在 `:data`；而 `:data` **不允许依赖 `:app`**。
 * 契约若声明在 `:app`，`:data` 的具体实现就必须反向引用上层（成环且编译不过）。
 * 与 `BehaviorSink` 同理：契约属于领域，实现属于基础设施。
 *
 * ### 这里不得出现任何 Android 类型
 *
 * `canUseExactAlarms()` 只回答"能不能用精确闹钟"这个布尔问题，
 * 不暴露 `Context` / `AlarmManager`——平台调用留给 `:data` 的实现。
 */
interface ReconcileGateway {

    fun loadSchedules(): List<Schedule>

    /** 含系统锚点行（`scheduleId == null`）。 */
    fun loadLeases(): List<AlarmLease>

    /** 该 Schedule 已生成过的实例数（`ordinal` 基线，永不重排）。 */
    fun ordinalBaseOf(scheduleId: String): Int

    /** 同一排期、同一时刻的实例身份和可提醒状态；已处理实例不能重新提醒。 */
    fun occurrenceAt(scheduleId: String, atMs: Long): ReminderOccurrence?

    /** The first generated instance owns its schedule day, including after a time move. */
    fun occurrenceOnDate(scheduleId: String, localDate: String): DatedReminderOccurrence? = null

    /**
     * 用户已推后的实例（FR-SCH-11），来自 `occurrences.snooze_until_utc`。
     *
     * **刻意不给默认实现**：默认返回空列表会让"网关忘了读这一列"静默通过，
     * 表现为「稍后」按钮点了没反应——而 DB 里明明写着推后时刻。
     * 与 `markFailed` 同一理由：这一列此前就是**谁也不读**的。
     *
     * 只返回 `snooze_until_utc` 非空的行；已过期的由 `Reconcile` 自行作废。
     */
    fun loadSnoozes(): List<SnoozedLease>

    /**
     * 带日期+时刻、没有 schedule 的一次性任务。
     *
     * 与 [loadSnoozes] 同理不给默认实现：漏读这一项会让一次性提醒
     * 静默不排闹钟，而 DB 与界面都显示正常。
     */
    fun loadTimedItems(): List<TimedItem>

    /**
     * 设备时区 id（IANA，如 `Asia/Shanghai`）。
     *
     * 系统锚点（每天的对账触发）按它派生的**本地 00:00**注册。
     * 之前这里返回的是可配置的日界小时——那个设置项已删除，
     * 日界固定 00:00，于是这个方法从"读用户设置"退化成"读时区"。
     */
    fun zoneId(): String

    fun canUseExactAlarms(): Boolean

    /** 把 `Register` / `Cancel` 写回 `android_alarms`；返回是否成功。 */
    fun commit(actions: List<ReconcileAction>): Boolean

    /**
     * 注册失败的租约落库，让"提醒为什么没响"可查。
     *
     * **刻意不给默认实现**：默认空实现会让"接了网关却没落库"静默通过，
     * 排查时只能靠猜。实现方必须给出真实的落库逻辑。
     */
    fun markFailed(occurrenceIds: List<String>)

    /**
     * 清理 `at_ms` 早于 [cutoffUtcMs] 的失效租约，返回删除行数。
     *
     * 每次对账调用一次，不另起定时器：对账本来就是开机、写操作、时区变更、
     * 闹钟触发后都会跑的入口。调用方传入本次已读入的 [leases]，避免重复全表查询。
     * 只有 `cancelled` 会过期——它没有消费者，却会让 [loadLeases] 的全表扫描
     * 随使用时长增长；`scheduled` 是对账唯一消费态，`fired` 承担当日通知节流，
     * 两者都不动。失败必须返回 0 而不是抛出：清理是尽力而为，不该让整次对账失败。
     */
    fun pruneStaleLeases(leases: List<AlarmLease>, cutoffUtcMs: Long): Int
}
