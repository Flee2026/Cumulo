package cumulo.data.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import cumulo.core.scheduling.AlarmKind
import cumulo.core.scheduling.ReconcileAction

/**
 * T29：把 `ReconcileAction` 真正落到 AlarmManager。
 *
 * 只做"执行"，**不做任何判断**——判定全在 `core-domain` 的 `Reconcile`（纯函数、可测）。
 *
 * ⚠ 原名 `AlarmAdmin`。在 Android 语境里 `Admin` 指向的是**设备管理**
 * （`DevicePolicyManager` / `DeviceAdminReceiver`），而这个对象既不管理设备、
 * 也不做任何决策——它只是把 `ReconcileAction` 翻译成 `AlarmManager` 调用。
 * 名字指向"管理"，实际是"执行"，故改 `AlarmExecutor`。
 */
object AlarmExecutor {

    /** A persisted reminder-series wakeup, not a maintenance anchor. */
    const val REMINDER_QUEUE_ALARM = "cumulo.delivery.queue"

    internal enum class RegistrationMethod { ALARM_CLOCK, EXACT_IDLE, WINDOW }

    internal fun registrationMethod(action: ReconcileAction.Register): RegistrationMethod =
        registrationMethod(
            action.kind,
            userFacing = action.scheduleId != null || action.occurrenceId == REMINDER_QUEUE_ALARM,
        )

    internal fun registrationMethod(action: ReconcileAction.RegisterItem): RegistrationMethod =
        registrationMethod(action.kind, userFacing = true)

    private fun registrationMethod(kind: AlarmKind, userFacing: Boolean): RegistrationMethod =
        when {
            kind == AlarmKind.WINDOW -> RegistrationMethod.WINDOW
            userFacing -> RegistrationMethod.ALARM_CLOCK
            else -> RegistrationMethod.EXACT_IDLE
        }

    /**
     * 执行一条动作。
     *
     * @return 是否成功。**失败必须上报**，不能吞掉——吞掉就等于静默漏提醒。
     */
    fun execute(
        context: Context,
        action: ReconcileAction,
        receiverClass: Class<*>,
    ): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return false
        return when (action) {
            is ReconcileAction.Cancel -> {
                AlarmIntent.cancel(context, action.occurrenceId, receiverClass)
                true
            }

            is ReconcileAction.CancelItem -> {
                AlarmIntent.cancel(
                    context,
                    cumulo.core.scheduling.ItemAlarmIds.of(action.itemId),
                    receiverClass,
                )
                true
            }

            is ReconcileAction.Register -> set(
                context, am, action.occurrenceId, action.atMs, registrationMethod(action), receiverClass,
            )

            is ReconcileAction.RegisterItem -> set(
                context, am,
                cumulo.core.scheduling.ItemAlarmIds.of(action.itemId),
                action.atMs, registrationMethod(action), receiverClass,
            )
        }
    }

    private fun set(
        context: Context,
        am: AlarmManager,
        occurrenceId: String,
        atMs: Long,
        method: RegistrationMethod,
        receiverClass: Class<*>,
    ): Boolean {
        val pi = runCatching { AlarmIntent.create(context, occurrenceId, receiverClass) }.getOrNull()
            ?: return false
        // 调用前守卫：Android 12+ 需要 SCHEDULE_EXACT_ALARM 权限，未授予时
        // setAlarmClock / setExactAndAllowWhileIdle 都受精确提醒权限约束。
        // 此处提前判否可避免走到异常路径，并把"权限缺失"与"系统异常"区分开，
        // 上层据此引导用户跳设置（见 AndroidPermissionGate.settingsIntent）。
        if (method != RegistrationMethod.WINDOW && !am.canScheduleExactAlarms()) {
            return false
        }
        return try {
            when (method) {
                RegistrationMethod.ALARM_CLOCK -> {
                    // User-requested ringing reminders also appear in the system's next-alarm UI.
                    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                        ?: return false
                    val show = PendingIntent.getActivity(context, 0, launch, AlarmIntent.flags())
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(atMs, show), pi)
                }

                RegistrationMethod.EXACT_IDLE -> {
                    // Maintenance anchors must not become visible alarm clocks.
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
                }

                RegistrationMethod.WINDOW -> {
                    // Android 12+ may widen short windows to ten minutes; delivery can be later.
                    am.setWindow(AlarmManager.RTC_WAKEUP, atMs, 30_000L, pi)
                }
            }
            true
        } catch (_: SecurityException) {
            // 没有 SCHEDULE_EXACT_ALARM 时会抛。**必须让上层知道**，
            // 不能在这里静默改成 setWindow 了事——那会掩盖权限问题。
            false
        }
    }

}
