package cumulo.app.notify

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import cumulo.app.AppContainer
import cumulo.app.AppGraph
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import cumulo.core.notification.NotificationChannels
import cumulo.core.notification.NotifyAction
import cumulo.core.notification.NotifyKind
import cumulo.core.notification.NotifyPayload
import cumulo.core.notification.NotifyTarget
import cumulo.core.notification.PendingReminder
import cumulo.core.notification.ReminderDispatcher
import cumulo.core.notification.ReminderRepeatPolicy
import cumulo.core.scheduling.AlarmKind
import cumulo.core.scheduling.ItemAlarmIds
import cumulo.core.scheduling.ReconcileAction
import cumulo.data.alarm.AlarmExecutor
import cumulo.data.alarm.AlarmIntent
import cumulo.data.repo.ReminderDeliveriesRepository
import java.time.LocalDate
import java.time.ZoneId

/** One process-wide gate serializes publications, repeat progress, and acknowledgements. */
object ReminderDeliveryService {
    const val QUEUE_ALARM = AlarmExecutor.REMINDER_QUEUE_ALARM
    private val gate = Any()

    fun onAlarm(context: Context, alarmKey: String) = synchronized(gate) {
        val container = AppGraph.container(context)
        val now = System.currentTimeMillis()
        val store = ReminderDeliveriesRepository(container.db)
        container.db.beginTransaction()
        val next = try {
            if (alarmKey != QUEUE_ALARM) {
                // Callbacks can arrive out of order. Ingest all currently due leases before draining.
                val due = container.db.query(
                    "SELECT DISTINCT occurrence_id FROM android_alarms WHERE state='scheduled' AND at_ms<=? ORDER BY at_ms",
                    arrayOf<Any?>(now),
                ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } } + alarmKey
                for (key in due) {
                    val target = target(container, key) ?: continue
                    if (!container.queries.occurrences.hasScheduledLeaseAt(key, target.scheduledAt)) continue
                    val settings = container.queries.settings
                    store.enqueue(PendingReminder.fromAlarm(key, target.itemId, target.occurrenceId,
                        target.originalDueAt, target.scheduledAt, now,
                        ReminderRepeatPolicy(settings.repeatCount(), settings.repeatIntervalMinutes())))
                    container.queries.occurrences.markLeaseFired(key)
                }
            }
            drain(context, container, store, now).also { container.db.setTransactionSuccessful() }
        } finally { container.db.endTransaction() }
        scheduleWake(context, next)
    }

    /** Boot, foreground and edits recover deferred requests without changing their original times. */
    fun reconcile(context: Context) = synchronized(gate) {
        val container = AppGraph.container(context)
        val store = ReminderDeliveriesRepository(container.db)
        container.db.beginTransaction()
        val next = try {
            drain(context, container, store, System.currentTimeMillis()).also { container.db.setTransactionSuccessful() }
        } finally { container.db.endTransaction() }
        scheduleWake(context, next)
    }

    /** 确认开始只停止该系列，不改变任务或发生项的业务状态。 */
    fun acknowledge(context: Context, deliveryId: String): Boolean = synchronized(gate) {
        val container = AppGraph.container(context)
        val store = ReminderDeliveriesRepository(container.db)
        container.db.beginTransaction()
        var acknowledged = false
        val next = try {
            acknowledged = store.acknowledge(deliveryId)
            drain(context, container, store, System.currentTimeMillis()).also { container.db.setTransactionSuccessful() }
        } finally { container.db.endTransaction() }
        scheduleWake(context, next)
        acknowledged
    }

    private fun drain(context: Context, container: AppContainer, store: ReminderDeliveriesRepository, now: Long): Long? {
        val settings = container.queries.settings
        NotificationChannelRegistrar.ensureChannels(context)
        return ReminderDispatcher(store).drain(
            now = now,
            notificationsEnabled = settings.notificationsEnabled(),
            channelEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                NotificationChannelRegistrar.isChannelOn(context, NotificationChannels.channelIdOf(NotifyKind.OCCURRENCE, settings.muted())),
            isValid = { request -> target(container, request.alarmKey)?.let {
                it.scheduledAt == request.scheduledAt && it.originalDueAt == request.originalDueAt && it.itemId == request.itemId
            } == true },
            publish = { request ->
                val target = target(container, request.alarmKey)
                target != null && publish(context, request, target, settings.muted())
            },
        )
    }

    private fun publish(context: Context, request: PendingReminder, target: Target, muted: Boolean): Boolean {
        val actions = buildMap {
            put(NotifyAction.START, NotifyActions.startAction(context, request.alarmKey, request.id))
            put(NotifyAction.COMPLETE, NotifyActions.completeAction(context, target.itemId, target.occurrenceId, request.alarmKey))
            target.occurrenceId?.let { id ->
                put(NotifyAction.SNOOZE, NotifyActions.snoozeAction(context, id))
                put(NotifyAction.SKIP, NotifyActions.skipAction(context, id))
            }
        }
        val payload = NotifyPayload(NotifyTarget.BUBBLE, request.alarmKey)
        val notification = NotifyBuilder.build(context, payload, NotifyKind.OCCURRENCE, target.title,
            cumulo.core.time.LocalDateResolver.minuteLabel(target.minute), actions,
            NotifyActions.openAppAction(context, request.alarmKey, target.date, target.minute), lint = false, muted = muted)
        return runCatching { ReminderAlarmService.publish(context, NotifyBuilder.idOf(payload), notification) }.getOrDefault(false)
    }

    private fun scheduleWake(context: Context, next: Long?) {
        if (next == null) {
            AlarmIntent.cancel(context, QUEUE_ALARM, AlarmFiredReceiver::class.java)
            return
        }
        val am = context.getSystemService(android.app.AlarmManager::class.java)
        val kind = if (am.canScheduleExactAlarms()) AlarmKind.EXACT else AlarmKind.WINDOW
        if (!AlarmExecutor.execute(context, ReconcileAction.Register(null, QUEUE_ALARM, next, kind), AlarmFiredReceiver::class.java)) {
            throw IllegalStateException("Unable to register persisted reminder retry")
        }
    }

    private data class Target(val itemId: String, val occurrenceId: String?, val title: String,
        val originalDueAt: Long, val scheduledAt: Long, val date: String, val minute: Int)

    private fun target(container: AppContainer, key: String): Target? {
        val itemId = ItemAlarmIds.itemIdOf(key)
        if (itemId != null) {
            val item = container.queries.items.byId(itemId) ?: return null
            if (item.deletedAt != null || item.status != ItemStatus.PENDING || item.kind != ItemKind.TASK ||
                item.taskSubtype != TaskSubtype.TODO || item.parentId != null) return null
            val date = item.dueDate ?: return null
            val minute = item.dueMinute ?: return null
            val zone = ZoneId.of(container.queries.settings.timezone())
            val at = LocalDate.parse(date).atStartOfDay(zone).plusMinutes(minute.toLong())
                .plusSeconds((item.dueSecond ?: 0).toLong()).toInstant().toEpochMilli()
            return Target(item.id, null, item.title, at, at, date, minute)
        }
        return container.db.query(
            """SELECT i.id, i.title, o.due_at_utc, COALESCE(o.snooze_until_utc,o.due_at_utc), o.local_date, o.local_minute
               FROM occurrences o JOIN schedules s ON s.id=o.schedule_id JOIN items i ON i.id=s.item_id
               WHERE o.id=? AND o.status IN ('pending','triggered') AND s.status='active' AND i.deleted_at IS NULL""",
            arrayOf(key),
        ).use { c -> if (!c.moveToFirst()) null else Target(c.getString(0), key, c.getString(1), c.getLong(2),
            c.getLong(3), c.getString(4), c.getInt(5)) }
    }
}
