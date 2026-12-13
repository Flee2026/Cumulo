package cumulo.core.notification

/**
 * 通知动作。
 *
 * ### 按钮**不得**直写 SQLite
 *
 * 每个动作只发一个 PendingIntent，经 Receiver → UseCase → 领域命令。
 * 这里只声明"动作是什么、携带什么"，**没有任何数据库或业务写入**——
 * 类型上就不可能违反它。
 */
enum class NotifyAction {
    /** 确定：停止本次重复提醒，不改变任务完成状态。 */
    START,

    /** 完成：施加该气泡上填的维度数值（`CompleteBubble`）。 */
    COMPLETE,

    /**
     * 稍后：只更新 `snooze_until_utc`，**不新建 Occurrence**。
     *
     * 语义与 [SKIP] 相反：snooze 只是把提醒往后挪、实例**仍是待办**。
     */
    SNOOZE,

    /**
     * 跳过：实例转 `dismissed`（`DismissOccurrence`）。
     *
     * 它与 [SNOOZE] 是两件事：snooze 只是把提醒往后挪；
     * skip 是"这件我今天不做"，跨日时不会再被标成"错过"。
     */
    SKIP,
    ;

    /** Intent action。**必须两两不同**。 */
    val intentAction: String get() = "cumulo.intent.action.NOTIFY_${name}"
}

/**
 * 通知指向什么。
 *
 * 原本有两个：`OCCURRENCE`（气泡实例）与 `CAPTURE`（临时捕捉）。
 * 捕捉已删除——气泡本身就是那个"临时事实"，所以通知**只**指向气泡。
 * 顺带解决了一个旧问题：原先 `CAPTURE` 通知没有"完成"可点，
 * 因为它压根没有 occurrence 行；现在只有一种目标，不必再分叉。
 */
enum class NotifyTarget { BUBBLE }

/**
 * 通知携带的载荷。**只放 id**，不放业务数据——
 * 触发时按 id 重新读库，永远读当前值。
 */
data class NotifyPayload(
    val target: NotifyTarget,
    /** `BUBBLE` 时是 `occurrence_id`。 */
    val targetId: String,
) {
    init {
        // targetId 为空意味着"这个通知指向不存在的东西"，
        // 后续按 id 查库必然失败，且失败发生在 Receiver → UseCase 深处，
        // 很难追溯到通知构建阶段。这里直接报错，把问题暴露在源头。
        require(targetId.isNotBlank()) {
            "NotifyPayload.targetId 不能为空（target=$target）：空 id 会导致后续查库静默失败"
        }
    }
}

object NotificationActions {

    /** 确定 / 稍后 / 跳过；旧通知的完成动作继续处理。 */
    fun actionsFor(target: NotifyTarget): List<NotifyAction> = when (target) {
        NotifyTarget.BUBBLE -> listOf(
            NotifyAction.START, NotifyAction.SNOOZE, NotifyAction.SKIP)
    }

    /** 按钮文案。**全部过 `NotificationCopy.lint`**。 */
    fun labelOf(a: NotifyAction): String = when (a) {
        NotifyAction.START -> "确定"
        NotifyAction.COMPLETE -> NotificationCopy.Labels.COMPLETE
        NotifyAction.SNOOZE -> NotificationCopy.Labels.SNOOZE
        NotifyAction.SKIP -> NotificationCopy.Labels.SKIP
    }

}
