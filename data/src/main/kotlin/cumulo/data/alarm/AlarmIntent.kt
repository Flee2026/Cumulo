package cumulo.data.alarm

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * T27 / FR-SCH-10：PendingIntent 构造。**只携带 `occurrence_id`**。
 *
 * ### 为什么只放 occurrence_id
 *
 * 通知侧一旦持有 item_id 或整条 Occurrence，就会有两个真相源：
 * 闹钟触发时读的是**快照里的**那份数据，而数据库可能已经变了。
 * 只放 `occurrence_id`，触发时按 id 重新读库——**永远读当前值**（N3）。
 *
 * ### 两个 flag 都不能少
 *
 * - `FLAG_IMMUTABLE`：Android 12（API 31）起**强制**。缺了会直接抛
 *   `IllegalArgumentException: Targeting S+ ... one of FLAG_IMMUTABLE or FLAG_MUTABLE`。
 *   这不是"建议"，是硬性要求。
 * - `FLAG_UPDATE_CURRENT`：复用同一个 PendingIntent 而不是新建。
 *   这是 FR-SCH-08「每个 Schedule 至多 1 个活跃闹钟」在 Intent 侧的保证——
 *   用 `FLAG_CANCEL_CURRENT` 会让旧闹钟悬空取消不掉，用不带 UPDATE 的默认行为
 *   则新设置的 extra 不生效（Snooze 改了时刻却拿到旧的）。
 *
 * ### 为什么用 `requestCode = occurrenceId.hashCode()`
 *
 * `PendingIntent` 的相等性只比较 `requestCode + action + data`（**不比较 extra**）。
 * 若所有闹钟共用一个 requestCode，它们会被判定为"同一个 Intent"，
 * 于是一次 `cancel` 会取消掉全部闹钟。必须让每个 occurrence 有独立 requestCode。
 */
object AlarmIntent {

    const val ACTION_ALARM = "cumulo.intent.action.ALARM_FIRED"
    const val EXTRA_OCCURRENCE_ID = "cumulo.extra.OCCURRENCE_ID"

    fun flags(): Int {
        var f = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) f = f or PendingIntent.FLAG_IMMUTABLE
        return f
    }

    fun create(
        context: Context,
        occurrenceId: String,
        receiverClass: Class<*>,
    ): PendingIntent {
        val intent = Intent(ACTION_ALARM)
            .setPackage(context.packageName)          // 显式，避免被其他应用抢
            .setClass(context, receiverClass)
            .putExtra(EXTRA_OCCURRENCE_ID, occurrenceId)
            // data 参与 PendingIntent 相等性判定，加进去进一步确保唯一
            .setData(android.net.Uri.parse("cumulo://alarm/$occurrenceId"))
        return PendingIntent.getBroadcast(
            context,
            occurrenceId.hashCode(),
            intent,
            flags(),
        )
    }

    /** 取消某个 occurrence 的闹钟。requestCode 与 data 都一致才匹配得上。 */
    fun cancel(context: Context, occurrenceId: String, receiverClass: Class<*>) {
        val pi = runCatching { create(context, occurrenceId, receiverClass) }.getOrNull() ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager
        am?.cancel(pi)
        pi.cancel()
    }
}
