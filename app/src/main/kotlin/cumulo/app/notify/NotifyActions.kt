package cumulo.app.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import cumulo.app.AppGraph
import cumulo.core.command.CompleteBubble
import cumulo.core.command.DismissOccurrence
import cumulo.core.command.SnoozeOccurrence
import cumulo.core.model.IdempotencyKey
import cumulo.core.notification.NotifyAction

/**
 * 通知动作的 PendingIntent。
 *
 * ### 为什么动作按钮**不得**直写数据库
 *
 * 每个动作只发一个 `PendingIntent`，由 [NotifyActionReceiver] → 领域命令 → sink 完成。
 * 如果让 PendingIntent 直接跑 SQL，就等于给通知开了一条绕过
 * 「统一事务模板 + 幂等键 + seq 分配」的旁路——
 * 而用户会连点两次「完成」正是这条旁路会出问题的地方。
 *
 * ### 幂等键在这里生成，而不是在 Receiver 里
 *
 * 同一个动作 PendingIntent 被点击多次时，`requestCode` 相同、系统可能复用同一个
 * PendingIntent 实例，所以键必须由**事件本身**确定性派生：
 * `(itemId, 此刻, "notify-complete")`。点第二次会算出不同的键——
 * 也就是说"用户想完成两次"是**两次不同的意图**，而"重放同一次点击"才会撞键。
 */
object NotifyActions {

    /** 只确认开始本次事项，不记完成、不施加维度数值。 */
    fun startAction(context: Context, alarmKey: String, deliveryId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(deliveryId, NotifyAction.START),
            Intent(context, NotifyActionReceiver::class.java).apply {
                action = NotifyAction.START.intentAction
                putExtra(EXTRA_ALARM_KEY, alarmKey)
                putExtra(EXTRA_DELIVERY_ID, deliveryId)
            },
            flags(),
        )

    /** 点击「完成」。`occurrenceId` 为空 = 一次性任务，此时 `alarmKey` 是 `item:<id>`。 */
    fun completeAction(
        context: Context,
        itemId: String,
        occurrenceId: String?,
        alarmKey: String,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(itemId, alarmKey, NotifyAction.COMPLETE),
            Intent(context, NotifyActionReceiver::class.java).apply {
                action = NotifyAction.COMPLETE.intentAction
                putExtra(EXTRA_ITEM_ID, itemId)
                occurrenceId?.let { putExtra(EXTRA_OCCURRENCE_ID, it) }
                putExtra(EXTRA_ALARM_KEY, alarmKey)
            },
            flags(),
        )

    /** 点击「稍后」。 */
    fun snoozeAction(context: Context, occurrenceId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(occurrenceId, NotifyAction.SNOOZE),
            Intent(context, NotifyActionReceiver::class.java).apply {
                action = NotifyAction.SNOOZE.intentAction
                putExtra(EXTRA_OCCURRENCE_ID, occurrenceId)
            },
            flags(),
        )

    /** 点击「跳过」。**不施加任何数值**，也不会在第二天变成"错过"。 */
    fun skipAction(context: Context, occurrenceId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(occurrenceId, NotifyAction.SKIP),
            Intent(context, NotifyActionReceiver::class.java).apply {
                action = NotifyAction.SKIP.intentAction
                putExtra(EXTRA_OCCURRENCE_ID, occurrenceId)
            },
            flags(),
        )

    /**
     * 点击**通知本体**：打开应用并直达该实例所在的具体时刻。
     *
     * 需求原文：「点击习惯提醒直达具体时刻」。动作按钮（完成/稍后/跳过）
     * 解决"这条怎么处理"，而点通知本体回答的是另一件事：
     * "这条指的是什么"——所以要落到日程页、选中那一天、滚到那一刻。
     *
     * 只带 `local_date` 与 `local_minute`，**不带业务数据**：与动作按钮同一条
     * 铁律（Intent 里的旧值可能是昨天的，页面按日期自己读库）。
     */
    fun openAppAction(
        context: Context,
        occurrenceId: String,
        localDate: String,
        localMinute: Int,
    ): PendingIntent {
        val intent = Intent(context, cumulo.ui.MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_FOCUS_DATE, localDate)
            putExtra(EXTRA_FOCUS_MINUTE, localMinute)
            putExtra(EXTRA_OCCURRENCE_ID, occurrenceId)
        }
        return PendingIntent.getActivity(
            context,
            requestCode(occurrenceId, "open-app"),
            intent,
            flags(),
        )
    }

    const val EXTRA_ITEM_ID = "cumulo.notify.item_id"
    const val EXTRA_OCCURRENCE_ID = "cumulo.notify.occurrence_id"
    /** 被触发的租约键：occurrence id 或一次性任务的 `item:<id>`。 */
    const val EXTRA_ALARM_KEY = "cumulo.notify.alarm_key"
    const val EXTRA_DELIVERY_ID = "cumulo.notify.delivery_id"
    /** 通知直达：要选中的日期（`YYYY-MM-DD`）。 */
    const val EXTRA_FOCUS_DATE = "cumulo.notify.focus_date"
    /** 通知直达：要滚到的时刻（一天内的分钟数）。 */
    const val EXTRA_FOCUS_MINUTE = "cumulo.notify.focus_minute"

    /**
     * `FLAG_IMMUTABLE` 是**必须**的：通知动作的 PendingIntent 会被系统进程持有，
     * 可变的 PendingIntent 等于把"改写别人 Intent 的能力"交给了通知栏与任何拿到它的组件。
     */
    private fun flags() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun requestCode(vararg parts: Any): Int =
        IdempotencyKey.newClientOpId(
            subjectId = parts.joinToString("|"),
            clientOpId = "pending-intent",
        ).let { it.take(6).toInt(16) }
}

/**
 * 通知动作接收端。**只做一件事**：把动作翻译成领域命令，交给 sink。
 */
class NotifyActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val occurrenceId = intent.getStringExtra(NotifyActions.EXTRA_OCCURRENCE_ID)
        val itemId = intent.getStringExtra(NotifyActions.EXTRA_ITEM_ID)
        val alarmKey = intent.getStringExtra(NotifyActions.EXTRA_ALARM_KEY) ?: occurrenceId ?: return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val container = AppGraph.container(context)
                val queries = container.queries
                val sink = container.commands
                val now = System.currentTimeMillis()
                val zone = java.time.ZoneId.systemDefault().id

                when (action) {
                    NotifyAction.START.intentAction -> {
                        val deliveryId = intent.getStringExtra(NotifyActions.EXTRA_DELIVERY_ID) ?: return@launch
                        if (!ReminderDeliveryService.acknowledge(context, deliveryId)) return@launch
                    }
                    NotifyAction.COMPLETE.intentAction -> {
                        val id = itemId ?: return@launch
                        // 通知完成时**不施加任何维度数值**：
                        // 用户在通知栏点一下无法表达"这次完成了多少"，
                        // 凭空按某个默认值施加，就是伪造一条他没填过的记录。
                        // 数值只在气泡编辑器里明确填写后才生效。
                        //
                        // 连点两次只写一次：第一次已把实例/条目置终态，
                        // 第二次再写会多出一条完成事件，撤销只抵消一条，
                        // 热力图仍留一个绿色格子。
                        val alreadyDone = if (occurrenceId != null) {
                            queries.occurrences.byId(occurrenceId)?.status ==
                                cumulo.core.model.OccurrenceStatus.DONE
                        } else {
                            queries.items.byId(id)?.status?.isTerminal() == true
                        }
                        if (!alreadyDone) {
                            sink.record(
                                CompleteBubble(
                                    itemId = id,
                                    occurrenceId = occurrenceId,
                                    dimensionValues = emptyMap(),
                                    occurredAtUtc = now,
                                    tzName = zone,
                                    clientOpId = IdempotencyKey.newClientOpId(
                                        subjectId = id,
                                        seq = now,
                                        clientOpId = "notify-complete",
                                    ),
                                    source = cumulo.core.model.EventSource.NOTIFICATION,
                                ),
                            )
                        }
                    }
                    NotifyAction.SNOOZE.intentAction -> {
                        val id = occurrenceId ?: return@launch
                        val offset = cumulo.core.scheduling.SnoozePolicy.NOTIFICATION_DEFAULT_OFFSET_MINUTES
                        sink.record(
                            SnoozeOccurrence(
                                occurrenceId = id,
                                snoozeUntilUtc = now + offset * 60_000L,
                            ),
                        )
                    }
                    NotifyAction.SKIP.intentAction -> {
                        val id = occurrenceId ?: return@launch
                        sink.record(DismissOccurrence(occurrenceId = id))
                    }
                }
                // 动作已生效，通知不再需要停留；不取消的话“完成”后按钮仍可连点。
                val notificationId = NotifyBuilder.idOf(
                        cumulo.core.notification.NotifyPayload(
                            cumulo.core.notification.NotifyTarget.BUBBLE,
                            alarmKey,
                        ),
                    )
                ReminderAlarmService.stop(context, notificationId)
                androidx.core.app.NotificationManagerCompat.from(context).cancel(notificationId)
                if (action != NotifyAction.START.intentAction) queries.occurrences.markLeaseFired(alarmKey)
                cumulo.app.boot.ReconcileScheduler.enqueue(context, cold = false)
            } finally {
                pending.finish()
            }
        }
    }
}
