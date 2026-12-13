package cumulo.app.notify

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.cumulo.mobile.R
import cumulo.core.notification.NotificationActions
import cumulo.core.notification.NotificationChannels
import cumulo.core.notification.NotificationCopy
import cumulo.core.notification.NotifyAction
import cumulo.core.notification.NotifyPayload

/** 渲染并发送通知；投递判定由调用方完成，动作及顺序由领域层定义。 */
object NotifyBuilder {

    /**
     * @param payload 仅携带目标类型与 id，动作执行时重新读库。
     * @param actionIntents 缺失的动作不显示按钮。
     * @param contentIntent 点击通知本体的去向；null 表示仅按钮可点。
     * @param lint 应用文案须校验；用户标题传 false，由系统处理长度省略。
     */
    fun build(
        context: Context,
        payload: NotifyPayload,
        kind: cumulo.core.notification.NotifyKind,
        title: String,
        text: String,
        actionIntents: Map<NotifyAction, PendingIntent>,
        contentIntent: PendingIntent? = null,
        lint: Boolean = true,
        muted: Boolean = false,
    ): android.app.Notification {
        if (lint) {
            NotificationCopy.lint(title).let { v ->
                require(v.isEmpty()) { "通知标题违反非游戏化铁律：${v.joinToString { it.hit }}" }
            }
            NotificationCopy.lint(text).let { v ->
                require(v.isEmpty()) { "通知正文违反非游戏化铁律：${v.joinToString { it.hit }}" }
            }
        }

        val builder = NotificationCompat.Builder(
            context,
            NotificationChannels.channelIdOf(kind, muted),
        )
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setPriority(
                when (NotificationChannels.of(kind).importance) {
                    cumulo.core.notification.Importance.HIGH -> NotificationCompat.PRIORITY_HIGH
                    cumulo.core.notification.Importance.LOW -> NotificationCompat.PRIORITY_LOW
                    cumulo.core.notification.Importance.DEFAULT -> NotificationCompat.PRIORITY_DEFAULT
                    cumulo.core.notification.Importance.NONE -> NotificationCompat.PRIORITY_MIN
                },
            )

        if (kind == cumulo.core.notification.NotifyKind.OCCURRENCE) {
            // The short alarm service owns playback; this notification only carries its actions.
            builder.setCategory(NotificationCompat.CATEGORY_ALARM)
                .setSilent(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }

        for (action in NotificationActions.actionsFor(payload.target)) {
            val pi = actionIntents[action] ?: continue
            builder.addAction(
                NotificationCompat.Action.Builder(
                    0,
                    NotificationActions.labelOf(action),
                    pi,
                ).build(),
            )
        }
        contentIntent?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    /** 同一 payload 复用稳定 id；系统禁用通知时返回 false。 */
    fun notify(
        context: Context,
        notificationId: Int,
        notification: android.app.Notification,
    ): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        NotificationManagerCompat.from(context).notify(notificationId, notification)
        return true
    }

    /** 使用目标名称派生 id，确保进程重启后仍更新同一条通知。 */
    fun idOf(payload: NotifyPayload): Int {
        var h = payload.target.name.hashCode()
        h = 31 * h + payload.targetId.hashCode()
        return if (h == 0) 0x5eed0001 else h
    }
}
