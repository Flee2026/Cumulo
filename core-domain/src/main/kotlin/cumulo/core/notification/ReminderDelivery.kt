package cumulo.core.notification

/** Settings are copied into each new reminder series. */
data class ReminderRepeatPolicy(
    val totalCount: Int = 6,
    val intervalMinutes: Int = 3,
) {
    init {
        require(totalCount in 1..99) { "Reminder count must be between 1 and 99" }
        require(intervalMinutes in 1..1440) { "Reminder interval must be between 1 and 1440 minutes" }
    }

    val intervalMs: Long get() = intervalMinutes * 60_000L
}

/** One finite series belongs to one due time or explicit snooze, not a daily shared quota. */
data class PendingReminder(
    val id: String,
    val alarmKey: String,
    val itemId: String,
    val occurrenceId: String?,
    val originalDueAt: Long,
    val scheduledAt: Long,
    val nextAttemptAt: Long,
    val totalCount: Int = 6,
    val deliveredCount: Int = 0,
    val intervalMs: Long = 180_000L,
    val lastDeliveredAt: Long? = null,
) {
    init {
        require(totalCount in 1..99)
        require(deliveredCount in 0..totalCount)
        require(intervalMs in 60_000L..86_400_000L)
    }

    companion object {
        fun fromAlarm(
            alarmKey: String,
            itemId: String,
            occurrenceId: String?,
            originalDueAt: Long,
            scheduledAt: Long,
            now: Long,
            policy: ReminderRepeatPolicy = ReminderRepeatPolicy(),
        ): PendingReminder = PendingReminder(
            id = "$alarmKey@$scheduledAt",
            alarmKey = alarmKey,
            itemId = itemId,
            occurrenceId = occurrenceId,
            originalDueAt = originalDueAt,
            scheduledAt = scheduledAt,
            nextAttemptAt = maxOf(now, scheduledAt),
            totalCount = policy.totalCount,
            intervalMs = policy.intervalMs,
        )
    }
}

interface ReminderDeliveryStore {
    fun pending(): List<PendingReminder>
    fun finish(id: String, status: String, reason: String?)
    fun defer(id: String, until: Long, reason: String)

    /** Increment this series, save its success time, and finish or schedule its next attempt atomically. */
    fun recordSuccess(id: String, deliveredAt: Long)
}

/** Caller serializes the drain, persistent progress, and publication side effect. */
class ReminderDispatcher(private val store: ReminderDeliveryStore) {
    fun drain(
        now: Long,
        notificationsEnabled: Boolean,
        channelEnabled: Boolean,
        isValid: (PendingReminder) -> Boolean,
        publish: (PendingReminder) -> Boolean,
    ): Long? {
        var next: Long? = null
        fun wakeAt(at: Long) {
            next = next?.let { minOf(it, at) } ?: at
        }
        val ordered = store.pending().sortedWith(compareBy<PendingReminder> { it.originalDueAt }.thenBy { it.id })
        for (request in ordered) {
            if (!isValid(request)) {
                store.finish(request.id, "cancelled", "item_changed")
                continue
            }
            if (!notificationsEnabled || !channelEnabled) {
                store.finish(request.id, "suppressed", if (!notificationsEnabled) "notifications_off" else "channel_off")
                continue
            }
            if (request.deliveredCount >= request.totalCount) {
                store.finish(request.id, "posted", "repeat_count_reached")
                continue
            }
            val earliest = maxOf(
                request.nextAttemptAt,
                request.scheduledAt,
                request.lastDeliveredAt?.plus(request.intervalMs) ?: Long.MIN_VALUE,
            )
            if (earliest > now) {
                wakeAt(earliest)
                continue
            }
            if (publish(request)) {
                store.recordSuccess(request.id, now)
                if (request.deliveredCount + 1 < request.totalCount) wakeAt(now + request.intervalMs)
            } else {
                val retry = now + request.intervalMs
                store.defer(request.id, retry, "publish_failed")
                wakeAt(retry)
            }
        }
        return next
    }
}
