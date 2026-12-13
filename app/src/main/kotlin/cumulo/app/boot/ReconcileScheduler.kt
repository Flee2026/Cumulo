package cumulo.app.boot

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cumulo.app.notify.AlarmFiredReceiver
import cumulo.core.scheduling.LeaseRetention
import cumulo.core.scheduling.Reconcile
import cumulo.core.scheduling.ReconcileAction
import cumulo.core.scheduling.ReconcileGateway
import cumulo.core.scheduling.ReconcileMode
import cumulo.core.scheduling.ReconcilePlan
import cumulo.data.alarm.AlarmExecutor
import cumulo.data.alarm.SqlReconcileGateway

/** 在后台执行提醒对账，界面首帧不等待系统注册。 */
object ReconcileScheduler {

    private const val WORK_NAME = "cumulo.reconcile"
    private const val KEY_COLD = "cold"
    private const val KEY_MODE = "mode"

    fun enqueue(context: Context, cold: Boolean) =
        enqueue(context, if (cold) ReconcileMode.COLD else ReconcileMode.WARM)

    fun enqueue(context: Context, mode: ReconcileMode) {
        val req = OneTimeWorkRequestBuilder<ReconcileWorker>()
            .setConstraints(Constraints.NONE)
            .setInputData(Data.Builder().putString(KEY_MODE, mode.name).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    internal fun modeOf(inputData: Data): ReconcileMode =
        inputData.getString(KEY_MODE)?.let { value ->
            ReconcileMode.entries.firstOrNull { it.name == value }
        } ?: if (inputData.getBoolean(KEY_COLD, true)) ReconcileMode.COLD else ReconcileMode.WARM
}

/** @JvmOverloads 保留 WorkManager 反射所需的双参构造器。 */
class ReconcileWorker @JvmOverloads constructor(
    appContext: Context,
    params: WorkerParameters,
    private val runner: ReconcileRunner =
        ReconcileRunner(appContext, SqlReconcileGateway(appContext)),
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): ListenableWorker.Result = withContext(Dispatchers.Default) {
        val result = runner.run(ReconcileScheduler.modeOf(inputData))
        try {
            cumulo.app.notify.ReminderDeliveryService.reconcile(applicationContext)
            result
        } catch (error: Exception) {
            android.util.Log.e("CumuloReminder", "Queue reconciliation failed", error)
            ListenableWorker.Result.retry()
        }
    }
}

/**
 * 串流程：计划 → 执行 → 记结果。
 *
 * 判定与顺序**全部**在 `core-domain` 的 `Reconcile`（纯函数、可 JVM 测）；
 * 这里只做 IO 与 Android 调用。
 */
class ReconcileRunner(private val context: Context, private val gateway: ReconcileGateway) {

    /** 瞬时注册失败返回 retry；权限缺失记录失败，等待授权后重新对账。 */
    suspend fun run(mode: ReconcileMode): ListenableWorker.Result {
        val gw = gateway
        val now = System.currentTimeMillis()
        val leases = gw.loadLeases()
        // 失效租约没有任何对账消费者，却会让 loadLeases() 的全表扫描越跑越慢。
        // 对账本来就是周期性入口（开机 / 写操作 / 时区变更 / 闹钟触发），
        // 顺手清一次即可，不新增定时器。删的只有 cancelled，规划只看 scheduled，
        // 本次计划结果不受影响。
        gw.pruneStaleLeases(leases, LeaseRetention.cutoffUtcMs(now))

        val input = cumulo.core.scheduling.ReconcileInput(
            schedules = gw.loadSchedules(),
            leases = leases,
            nowUtcMs = now,
            mode = mode,
            canUseExact = gw.canUseExactAlarms(),
            ordinalBase = gw::ordinalBaseOf,
            // 「稍后」推后的实例覆盖规则推导出的时刻。没有这一项，
            // 用户点「稍后」后闹钟仍按原时刻响，而 DB 里 snooze_until_utc
            // 已是新值——两者不一致，且没有任何一方报错。
            snoozes = gw.loadSnoozes(),
            // 一次性待办：没有 schedule，只按条目自身日期+时刻注册。
            timedItems = gw.loadTimedItems(),
            occurrenceAt = gw::occurrenceAt,
            occurrenceOnDate = gw::occurrenceOnDate,
        )
        val plan: ReconcilePlan = Reconcile.plan(input)

        // 日切锚点按设置时区的本地 00:00 注册，使用独立预算。
        val anchors = Reconcile.planAnchors(
            specs = listOf(
                cumulo.core.scheduling.AnchorSpec(
                    cumulo.core.scheduling.AnchorIds.DAY_ROLL,
                    0,
                ),
            ),
            leases = leases,
            nowUtcMs = now,
            zone = java.time.ZoneId.of(gw.zoneId()),
            mode = mode,
        )
        val actions = anchors + plan.actions + Reconcile.planTimedItems(input)

        val registers: List<ReconcileAction> =
            actions.filterIsInstance<ReconcileAction.Register>() +
                actions.filterIsInstance<ReconcileAction.RegisterItem>()
        val cancels: List<ReconcileAction> =
            actions.filterIsInstance<ReconcileAction.Cancel>() +
                actions.filterIsInstance<ReconcileAction.CancelItem>()

        // 先取消再注册：避免同一 occurrence 的新旧闹钟短暂共存
        for (c in cancels) AlarmExecutor.execute(context, c, AlarmFiredReceiver::class.java)

        // ⚠ 注册失败必须被看见。原实现丢弃 AlarmExecutor 的返回值，
        // 于是"缺 SCHEDULE_EXACT_ALARM 权限"（Android 14 默认不授予）时
        // 每次都返回 false、闹钟一个都没注册上，但这里照样 markFinished
        // 并报 success——用户侧表现为"提醒全部静默丢失"，日志却一片绿。
        var permanentFailure = false
        val failedRegisters = ArrayList<String>()
        for (r in registers) {
            val ok = AlarmExecutor.execute(context, r, AlarmFiredReceiver::class.java)
            if (!ok) {
                failedRegisters += when (r) {
                    is ReconcileAction.Register -> r.occurrenceId
                    is ReconcileAction.RegisterItem ->
                        cumulo.core.scheduling.ItemAlarmIds.of(r.itemId)
                    else -> continue
                }
                // 权限缺失是永久状态：重试只会白耗电，且淹没真正的瞬时错误。
                if (!gw.canUseExactAlarms()) permanentFailure = true
            }
        }
        // 先落库再标失败：`commit` 为每个 Register 写下 `scheduled` 行，
        // 而 `markFailed` 要更新的正是这些行。顺序反过来的话行还不存在，
        // `markFailed` 会更新到 0 行且不报错，DB 里就留下"没注册上却写着 scheduled"的谎言。
        if (!gw.commit(actions)) {
            // 整个租约+实例事务已回滚，可 OS 侧闹钟却已经注册上了：此刻报 success
            // 等于让 DB 谎称"没注册"，是一次静默失真。交给 WorkManager 退避重试，
            // 让 DB 追上 OS 的真实状态。
            // 但缺精确闹钟权限是永久状态，重试只会白耗电，优先级更高。
            return if (permanentFailure) {
                ListenableWorker.Result.failure()
            } else {
                ListenableWorker.Result.retry()
            }
        }

        if (failedRegisters.isNotEmpty()) {
            gw.markFailed(failedRegisters)
        }

        return if (permanentFailure) {
            ListenableWorker.Result.failure()
        } else if (failedRegisters.isNotEmpty()) {
            // 瞬时失败：交给 WorkManager 指数退避重试
            ListenableWorker.Result.retry()
        } else {
            ListenableWorker.Result.success()
        }
    }
}
