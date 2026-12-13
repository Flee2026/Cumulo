package cumulo.data.repo

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.notification.ReminderRepeatPolicy

/** `app_meta` preferences; each reminder snapshots its repeat settings when created. */
class SettingsRepository(private val db: SupportSQLiteDatabase) {

    object Keys {
        /** 设备时区。归属日与系统锚点都跟着它走。 */
        const val TIMEZONE = "timezone"

        /** 提醒总开关。关掉 = 完全不投递通知（应用内仍可见）。 */
        const val NOTIFICATIONS_ENABLED = "notifications_enabled"

        /** 静音开关。开 = 照发通知，但不响不震动。 */
        const val MUTED = "muted"

        /** 上次建渠道时用的静音值；缺失 = 还没建过，必须建。 */
        const val CHANNELS_MUTED = "channels_muted"

        const val REMINDER_REPEAT_COUNT = "reminder_repeat_count"
        const val REMINDER_REPEAT_INTERVAL_MINUTES = "reminder_repeat_interval_minutes"
    }

    fun get(key: String): String? =
        db.query("SELECT value FROM app_meta WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }

    fun getLongOrNull(key: String): Long? = get(key)?.toLongOrNull()

    fun getBoolOrNull(key: String): Boolean? = when (get(key)) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }

    fun getBool(key: String, fallback: Boolean): Boolean = getBoolOrNull(key) ?: fallback

    fun put(key: String, value: String) {
        db.execSQL(
            "INSERT OR REPLACE INTO app_meta (key, value, updated_at) VALUES (?,?,?)",
            arrayOf<Any?>(key, value, System.currentTimeMillis()),
        )
    }

    fun putBool(key: String, value: Boolean) = put(key, if (value) "1" else "0")

    fun putLong(key: String, value: Long) = put(key, value.toString())

    // ── 语义化访问器 ────────────────────────────────────────────────────

    fun timezone(): String = get(Keys.TIMEZONE) ?: java.time.ZoneId.systemDefault().id

    /** 提醒总开关。默认开——新装应用不该是安静的。 */
    fun notificationsEnabled(): Boolean = getBool(Keys.NOTIFICATIONS_ENABLED, true)

    fun setNotificationsEnabled(enabled: Boolean) = putBool(Keys.NOTIFICATIONS_ENABLED, enabled)

    /** 静音。默认关。 */
    fun muted(): Boolean = getBool(Keys.MUTED, false)

    fun setMuted(muted: Boolean) = putBool(Keys.MUTED, muted)

    /** 上次建渠道用的静音值；`null` = 还没记录过。 */
    fun channelsMuted(): Boolean? = getBoolOrNull(Keys.CHANNELS_MUTED)

    fun setChannelsMuted(muted: Boolean) = putBool(Keys.CHANNELS_MUTED, muted)

    fun repeatCount(): Int = get(Keys.REMINDER_REPEAT_COUNT)?.toIntOrNull()
        ?.takeIf { it in 1..99 } ?: 6

    fun setRepeatCount(count: Int) {
        require(count in 1..99) { "Repeat count must be between 1 and 99" }
        put(Keys.REMINDER_REPEAT_COUNT, count.toString())
    }

    fun repeatIntervalMinutes(): Int = get(Keys.REMINDER_REPEAT_INTERVAL_MINUTES)?.toIntOrNull()
        ?.takeIf { it in 1..1440 } ?: 3

    fun setRepeatIntervalMinutes(minutes: Int) {
        require(minutes in 1..1440) { "Repeat interval must be between 1 and 1440 minutes" }
        put(Keys.REMINDER_REPEAT_INTERVAL_MINUTES, minutes.toString())
    }

    fun repeatPolicy(): ReminderRepeatPolicy = ReminderRepeatPolicy(repeatCount(), repeatIntervalMinutes())

    /**
     * 全部键值。**导出用**——`settings.md` 就是这张表。
     *
     * **时区不在其中**：它是设备派生值（`timezone()` 在没有记录时直接取系统时区），
     * 而不是用户填的偏好。把它写进导出文件、再导到另一台设备上，会把那台设备
     * 正确的时区覆盖成导出者的——之后它所有归属日与闹钟锚点都错一小时。
     * 早前这里导了三组，而 `MarkdownIo.applyImport` 照单全收，于是这条路径真实存在过。
     */
    fun exportable(): Map<String, String> = linkedMapOf(
        Keys.NOTIFICATIONS_ENABLED to if (notificationsEnabled()) "1" else "0",
        Keys.MUTED to if (muted()) "1" else "0",
        Keys.REMINDER_REPEAT_COUNT to repeatCount().toString(),
        Keys.REMINDER_REPEAT_INTERVAL_MINUTES to repeatIntervalMinutes().toString(),
    )
}
