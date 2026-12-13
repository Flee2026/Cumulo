package cumulo.app.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.net.Uri
import android.content.Context
import androidx.annotation.XmlRes
import cumulo.core.notification.Importance
import cumulo.core.notification.NotificationChannels
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import app.cumulo.mobile.R

/** 注册领域定义的通知渠道，名称与说明从 XML 资源解析。 */
object NotificationChannelRegistrar {

    /** 首屏前注册渠道；importance 创建后不能由应用重新设定。 */
    fun ensureChannels(context: Context) {
        val settings = cumulo.app.AppGraph.container(context).queries.settings
        val muted = settings.muted()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val allExist = NotificationChannels.ALL.all {
            nm.getNotificationChannel(it.channelId) != null
        }
        val mutedChannelsExist = NotificationChannels.ALL.all {
            nm.getNotificationChannel(it.channelId + NotificationChannels.MUTED_SUFFIX) != null
        }
        // 状态未变且所需渠道齐全时，保留用户的系统设置。
        if (settings.channelsMuted() == muted && allExist && (!muted || mutedChannelsExist)) return
        applyMute(context, muted)
        settings.setChannelsMuted(muted)
    }

    /**
     * 静音使用独立的 LOW 渠道，取消时删除静音渠道，保留正式渠道及用户设置。
     * 不通过删除重建正式渠道修改 importance；通知总开关由投递策略处理。
     */
    fun applyMute(context: Context, muted: Boolean) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val metadata = parseChannels(context, R.xml.notification_channels).associateBy { it.id }

        for (def in NotificationChannels.ALL) {
            val meta = metadata[def.channelId]

            // 同 id 注册保留已有渠道的 importance 和用户设置。
            val normal = NotificationChannel(
                def.channelId,
                meta?.name ?: def.channelId,
                when (def.importance) {
                    Importance.HIGH -> NotificationManager.IMPORTANCE_HIGH
                    Importance.DEFAULT -> NotificationManager.IMPORTANCE_DEFAULT
                    Importance.LOW -> NotificationManager.IMPORTANCE_LOW
                    Importance.NONE -> NotificationManager.IMPORTANCE_NONE
                },
            )
            meta?.description?.takeIf { it.isNotEmpty() }?.let { normal.description = it }
            if (def.channelId == NotificationChannels.channelIdOf(cumulo.core.notification.NotifyKind.OCCURRENCE)) {
                normal.setSound(
                    reminderSound(context),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                normal.enableVibration(true)
                normal.vibrationPattern = ReminderAlarmService.alarmPattern(null)
            }
            nm.createNotificationChannel(normal)

            val mutedId = def.channelId + NotificationChannels.MUTED_SUFFIX
            if (muted) {
                val silent = NotificationChannel(
                    mutedId,
                    meta?.name ?: def.channelId,
                    NotificationManager.IMPORTANCE_LOW,
                )
                meta?.description?.takeIf { it.isNotEmpty() }?.let { silent.description = it }
                silent.setSound(null, null)
                silent.enableVibration(false)
                nm.createNotificationChannel(silent)
            } else {
                nm.deleteNotificationChannel(mutedId)
            }
        }
    }

    internal fun reminderSound(context: Context): Uri = Uri.parse(
        "android.resource://${context.packageName}/raw/${context.resources.getResourceEntryName(R.raw.cumulo_reminder)}",
    )

    /** 用户在系统设置中关闭渠道后，其 importance 为 IMPORTANCE_NONE。 */
    fun isChannelOn(context: Context, channelId: String): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.getNotificationChannel(channelId)?.importance !=
            NotificationManager.IMPORTANCE_NONE
    }

    internal fun parseChannels(context: Context, @XmlRes resId: Int): List<ChannelMeta> {
        val result = mutableListOf<ChannelMeta>()
        val parser = context.resources.getXml(resId)
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "channel") {
                    result += ChannelMeta(
                        id = parser.getAttributeValue(null, "id").orEmpty(),
                        name = parser.textAttr(context, "name"),
                        description = parser.textAttr(context, "description"),
                    )
                }
                event = parser.next()
            }
        } catch (e: XmlPullParserException) {
            // 保留已解析部分，缺失名称由注册方回退为 channelId。
        } finally {
            parser.close()
        }
        return result
    }

    /** 资源引用须先解析为字符串，避免将编译后的 @资源编号显示给用户。 */
    private fun android.content.res.XmlResourceParser.textAttr(
        context: Context,
        name: String,
    ): String {
        val resId = getAttributeResourceValue(null, name, 0)
        return if (resId != 0) context.getString(resId) else getAttributeValue(null, name).orEmpty()
    }

    internal data class ChannelMeta(
        val id: String,
        val name: String,
        val description: String,
    )
}
