package cumulo.core.notification

/**
 * T30 / FR-NOT-04：8 个通知渠道。
 *
 * ### B121：TC-134 与 SDD §5.6.1 是**两套名字**，不是同一件事
 *
 * - TC-134 的 8 个 ID（`reminder`/`flow_alert`/`widget`/`cumulo_task_reminders`/`missed_day`/
 *   `achievement`/`import_result`/`system`）是**注册到 `NotificationManager` 的 channelId**
 * - SDD §5.6.1 的 8 个 `kind`（`occurrence`/`day_start`/`day_end`/`missed`/`streak`/
 *   `achievement`/`plan_review`/`flow_alert`）是**业务触发类型**
 *
 * 二者是"业务类型 → 渠道"的**多对一**关系。文档**从未给出映射表**，
 * 于是两处各有 3 项对不上（`widget`/`import_result`/`system` 在 SDD 里无名；
 * `day_start`/`day_end`/`streak`/`plan_review` 在 TC-134 里无 ID）。
 *
 * 没有这张表，TC-134 与 SDD §5.6.1 永远无法共同验收。这里把它定死。
 */

/** 业务触发类型。 */
enum class NotifyKind {
    /** Schedule 到点。 */
    OCCURRENCE,

    /** 每日日界后「今天有 5 件日常」。 */
    DAY_START,

    /** 睡前未完成「还剩 2 件没打卡」。 */
    DAY_END,

    /** 日切后汇总「昨天错过了 3 件」。 */
    MISSED,

    /** 连续 7/21/66/180/365 天。 */
    STREAK,

    ACHIEVEMENT,

    /** 周日复盘。 */
    PLAN_REVIEW,

    /** 最近 3 次 EMA 输入均偏低。 */
    FLOW_ALERT,

    /** 导入结果回执。 */
    IMPORT_RESULT,

    /** 小部件一键打卡的回执。 */
    WIDGET,
}

/**
 * Android importance。
 *
 * ### B124：这层实际上不参与降噪
 *
 * | 级别 | 声音 | heads-up | 状态栏图标 |
 * |---|---|---|---|
 * | HIGH(4) | **有** | 可显示 | 有 |
 * | DEFAULT(3) | **有** | 无 | 有 |
 * | LOW(2) | 无 | 无 | **无** |
 * | NONE(0) | 等同关闭 | — | — |
 *
 * 6 个 LOW 渠道在安静时间之外也**完全静默、只在通知抽屉可见**。
 * 也就是说 importance 不提供降噪能力——真正的降噪只有安静时间与每日上限两道闸。
 *
 * 另注：渠道创建后**不可编程修改 importance**（系统限制），
 * 所以"运行时按安静时间切换 importance"根本做不到，降噪只能在**发布前拦截**。
 */
enum class Importance { HIGH, DEFAULT, LOW, NONE }

/** 渠道定义。`kinds` 非空且互斥，构造即校验。 */
data class ChannelDef(
    val channelId: String,
    val kinds: Set<NotifyKind>,
    val importance: Importance,
    val defaultEnabled: Boolean,
) {
    init {
        require(kinds.isNotEmpty()) { "渠道 $channelId 必须至少承载一种 kind" }
    }
}

object NotificationChannels {

    /**
     * ### B121：kind ↔ channelId 唯一映射真源
     *
     * 这是**整个项目唯一**的 kind→channelId 映射定义处。TC-134 的 8 个 channelId
     * 与 SDD §5.6.1 的 kind 在此一一对应，任何其他代码需要"这个 kind 走哪个渠道"
     * 都必须通过 [of] / [channelIdOf] 查询，**禁止**在别处硬编码字符串。
     *
     * 改这里的顺序不影响行为；但**增减项必须同步**校验（见下方 init）。
     */
    private val KIND_CHANNEL_MAP: Map<NotifyKind, String> = mapOf(
        // TC-134 channelId ← SDD §5.6.1 kind
        NotifyKind.OCCURRENCE to "cumulo_task_reminders",
        NotifyKind.DAY_START to "reminder",
        NotifyKind.DAY_END to "reminder",
        NotifyKind.MISSED to "missed_day",
        NotifyKind.STREAK to "system",
        NotifyKind.ACHIEVEMENT to "achievement",
        NotifyKind.PLAN_REVIEW to "system",
        NotifyKind.FLOW_ALERT to "flow_alert",
        NotifyKind.IMPORT_RESULT to "import_result",
        NotifyKind.WIDGET to "widget",
    )

    /**
     * 8 个渠道。**`kinds` 互斥且覆盖全部 10 种 kind**——
     * 加一种 kind 却忘了分配渠道，这里会直接抛错，而不是静默不通知。
     */
    val ALL: List<ChannelDef> = listOf(
        // ── DEFAULT：出声 ──
        ChannelDef("cumulo_task_reminders", setOf(NotifyKind.OCCURRENCE), Importance.HIGH, true),
        ChannelDef("missed_day", setOf(NotifyKind.MISSED), Importance.DEFAULT, true),
        ChannelDef("achievement", setOf(NotifyKind.ACHIEVEMENT), Importance.DEFAULT, true),
        // ── LOW：无声、不进状态栏 ──
        ChannelDef("reminder",
            setOf(NotifyKind.DAY_START, NotifyKind.DAY_END), Importance.LOW, true),
        ChannelDef("system",
            setOf(NotifyKind.STREAK, NotifyKind.PLAN_REVIEW), Importance.LOW, true),
        ChannelDef("import_result", setOf(NotifyKind.IMPORT_RESULT), Importance.LOW, true),
        ChannelDef("widget", setOf(NotifyKind.WIDGET), Importance.LOW, true),
        // flow_alert 默认**关闭**（FR-NOT-08）
        ChannelDef("flow_alert", setOf(NotifyKind.FLOW_ALERT), Importance.LOW, false),
    )

    init {
        // B121：断言 KIND_CHANNEL_MAP 与 ALL 表达同一份映射。
        // 若有人在 ALL 里改了分配却忘了 KIND_CHANNEL_MAP（或反之），
        // 这里立即报错，而不是让两处映射在运行时悄悄不一致。
        val fromAll = ALL.flatMap { c -> c.kinds.map { it to c.channelId } }.toMap()
        require(KIND_CHANNEL_MAP == fromAll) {
            "KIND_CHANNEL_MAP 与 ALL 的映射不一致：map=$KIND_CHANNEL_MAP, all=$fromAll"
        }

        val seen = ALL.flatMap { it.kinds }
        require(seen.size == NotifyKind.values().size) {
            "每种 kind 都必须恰好归入一个渠道；漏了：${NotifyKind.values().toSet() - seen}"
        }
    }

    private val BY_KIND = ALL.flatMap { c -> c.kinds.map { it to c } }.toMap()

    fun of(kind: NotifyKind): ChannelDef = BY_KIND[kind]
        ?: error("kind $kind 未分配渠道（B121：新增 kind 必须同时分配渠道）")

    fun channelIdOf(kind: NotifyKind): String = of(kind).channelId

    /**
     * 静音时使用的伴生渠道：与正式渠道同文案，但以 LOW 创建。
     * 不能改正式渠道的 importance（系统永久锁死），也不能依赖 `sound=null`
     * 静音（DEFAULT 仍会回落到系统提示音），所以只能换一个渠道 id。
     */
    fun mutedChannelIdOf(kind: NotifyKind): String = of(kind).channelId + MUTED_SUFFIX

    fun channelIdOf(kind: NotifyKind, muted: Boolean): String =
        if (muted) mutedChannelIdOf(kind) else channelIdOf(kind)

    const val MUTED_SUFFIX = "_muted"

    /** 渠道被关（importance == NONE）时不产生通知。 */
    fun isEnabled(kind: NotifyKind): Boolean = of(kind).defaultEnabled
}
