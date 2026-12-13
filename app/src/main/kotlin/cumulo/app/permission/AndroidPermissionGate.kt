package cumulo.app.permission

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import androidx.core.content.ContextCompat
import cumulo.core.permission.GrantState
import cumulo.core.permission.PermissionKind
import cumulo.core.permission.PermissionSnapshot
import cumulo.core.permission.RequestLog

/**
 * T28：把平台上的真实权限状态读成 `PermissionSnapshot`。
 *
 * 判定逻辑在 `core-domain`（纯函数、可测）；这里只做"读平台 + 跳设置"，
 * **不写任何业务判断**，这样 T28 的核心断言能在 JVM 上跑，不必起模拟器。
 */
object AndroidPermissionGate {

    /** 请求历史的落盘位置（见 [loadLog] / [recordRequest]）。 */
    private const val PREFS = "cumulo_permission"
    private const val KEY_PREFIX = "request_count."

    /**
     * 读取快照。
     *
     * ### "永久拒绝"必须靠请求历史才能判定
     *
     * `shouldShowRequestPermissionRationale()` 在两种情况下**都返回 false**：
     * ① 从没问过 ② 用户选了"不再询问"。
     * 只看它无法区分，于是"从没问过"会被误判成"永久拒绝" → 永远不给弹窗，
     * 用户第一次进来就再也看不到授权请求。
     *
     * 所以必须结合 `RequestLog`：问过 && 未授予 && 不给解释 == 永久拒绝。
     */
    fun snapshot(
        context: Context,
        log: RequestLog,
        shouldShowRationale: (String) -> Boolean,
    ): PermissionSnapshot {
        val notif = readPostNotifications(context, log, shouldShowRationale)
        val exact = readExactAlarm(context)
        return PermissionSnapshot(postNotifications = notif, exactAlarm = exact)
    }

    private fun readPostNotifications(
        context: Context,
        log: RequestLog,
        shouldShowRationale: (String) -> Boolean,
    ): GrantState {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) return GrantState.Granted

        val askedBefore = log.countOf(PermissionKind.POST_NOTIFICATIONS) > 0
        val permanently = askedBefore && !shouldShowRationale(Manifest.permission.POST_NOTIFICATIONS)
        return GrantState.Denied(permanently = permanently)
    }

    private fun readExactAlarm(context: Context): GrantState {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return GrantState.Denied()
        return if (am.canScheduleExactAlarms()) GrantState.Granted else GrantState.Denied()
    }

    /**
     * 读回持久化的请求历史。
     *
     * ### 为什么必须落盘，不能只在内存里
     *
     * `RequestLog` 若只活在进程里，重启即归零，`readPostNotifications` 的
     * `askedBefore` 就恒为 `false`，"永久拒绝"**永远判不出来**——
     * 于是每次冷启动都对已选"不再询问"的用户再 `launch` 一次弹窗：
     * 系统不弹、也不抛异常，用户看到的是"点了没反应"（TC-133 要防的正是这个）。
     *
     * ### 为什么用 SharedPreferences 而不进库
     *
     * 这是**设备状态**，不是用户数据：它既不进导出归档、也不该被"清空数据"抹掉
     * （库清了，系统里的授权状态并没有变）。
     */
    fun loadLog(context: Context): RequestLog {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val counts = PermissionKind.entries.mapNotNull { kind ->
            val n = prefs.getInt(KEY_PREFIX + kind.name, 0)
            if (n > 0) kind to n else null
        }.toMap()
        return RequestLog(counts)
    }

    /**
     * 记一笔"已发起过请求"。
     *
     * **只增不减**：清掉等于把用户重新当成"从没问过"，永久拒绝判定随即失效。
     * 必须在**发起弹窗前**调用——TC-133 断言的是弹窗发起次数不再增长。
     *
     * 增量语义走 `RequestLog.bump`，不在这里另写一份 +1——两份实现迟早分岔。
     */
    fun recordRequest(context: Context, kind: PermissionKind) {
        val next = loadLog(context).bump(kind)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for ((k, n) in next.counts) editor.putInt(KEY_PREFIX + k.name, n)
        editor.apply()
    }

    /**
     * 发起 `POST_NOTIFICATIONS` 运行时权限请求。
     *
     * ### 为什么由 Activity 发起、不由这里发起
     *
     * `requestPermissions` 必须由 Activity 调用（结果在 `onRequestPermissionsResult` 回流），
     * 而本对象是 `object`、不持有 Activity 引用。这里只做两件事：
     * ① 返回标准权限名数组，避免调用方手敲字符串；
     * 本应用最低 API 34，始终提供该权限名。
     *
     * 调用方拿到数组后发起请求，并**在发起前**调 [recordRequest] 记一笔——
     * 那是"永久拒绝"判定的依据（见 `readPostNotifications` 与 [loadLog]）。
     */
    fun requestPostNotificationsPermissions(): Array<String> {
        return arrayOf(Manifest.permission.POST_NOTIFICATIONS)
    }
}
