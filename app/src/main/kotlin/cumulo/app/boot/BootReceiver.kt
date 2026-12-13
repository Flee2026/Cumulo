package cumulo.app.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * T29 / FR-SCH-16：对账触发点。
 *
 * ### B115：为什么**不**注册 `LOCKED_BOOT_COMPLETED`
 *
 * FR-SCH-16 把 `LOCKED_BOOT_COMPLETED` 列进了触发时机，但这里有个硬冲突：
 * 该广播在**用户首次解锁之前**送达，而本应用的数据库默认位于
 * **凭据加密（CE）存储**——此时打开数据库会直接抛异常。
 *
 * 要让它在锁屏状态下可用，必须同时做到：
 * ① `android:directBootAware="true"`，且
 * ② 把数据库迁移到**设备加密（DE）存储**（`createDeviceProtectedStorageContext()`）
 *
 * 对一个单人自用、数据全在本机的应用，代价（双存储上下文、迁移、两套路径）
 * 明显大于收益。**定案：不注册 `LOCKED_BOOT_COMPLETED`**，
 * 诚实的行为是「首次解锁后提醒全部恢复」，而不是假装锁屏期间也能响。
 *
 * ### 其余四个必须注册
 *
 * | 广播 | 为什么 |
 * |---|---|
 * | `BOOT_COMPLETED` | 重启后 AlarmManager 全空，必须重建（NFR-REL-01） |
 * | `MY_PACKAGE_REPLACED` | 应用升级同样会清空闹钟 |
 * | `TIMEZONE_CHANGED` | `start_local + anchor_tz` 存的是壁钟，改时区后 UTC 必须重算（FR-SCH-04） |
 * | `TIME_SET` | 用户手动改了系统时间，实例时刻随之失效 |
 *
 * 这四个**全部走 COLD 模式**——它们都意味着 OS 侧或时刻基准已经变了，
 * 不能相信 DB 里 `state='scheduled'` 的旧标记。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 显式白名单：仅放行清单里声明的 action，多余注册的 action 静默丢弃，
        // 避免 `when` 的 else 隐式放行导致任意广播触发对账。
        if (intent.action !in ACTIONS) return

        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            -> ReconcileScheduler.enqueue(context, cold = true)

            // 权限恢复（用户在设置里打开 SCHEDULE_EXACT_ALARM）也走 COLD：
            // 权限被关时系统会把已注册的精确闹钟静默收回
            android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                ReconcileScheduler.enqueue(context, cold = true)
        }
    }

    companion object {
        /** 清单里声明的 action 集合，便于 Manifest 与此处的单一事实源对齐。 */
        val ACTIONS = arrayOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
