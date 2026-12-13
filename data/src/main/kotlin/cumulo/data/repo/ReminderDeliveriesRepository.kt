package cumulo.data.repo

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.notification.PendingReminder
import cumulo.core.notification.ReminderDeliveryStore

class ReminderDeliveriesRepository(private val db: SupportSQLiteDatabase) : ReminderDeliveryStore {
    fun enqueue(request: PendingReminder) {
        db.execSQL(
            """INSERT OR IGNORE INTO reminder_deliveries
               (id, alarm_key, item_id, occurrence_id, original_due_at, scheduled_at,
                next_attempt_at, total_count, delivered_count, interval_ms, posted_at, status)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,'queued')""",
            arrayOf<Any?>(request.id, request.alarmKey, request.itemId, request.occurrenceId,
                request.originalDueAt, request.scheduledAt, request.nextAttemptAt, request.totalCount,
                request.deliveredCount, request.intervalMs, request.lastDeliveredAt),
        )
    }

    override fun pending(): List<PendingReminder> = db.query(
        "SELECT * FROM reminder_deliveries WHERE status='queued' ORDER BY next_attempt_at, original_due_at, id",
    ).use { c -> buildList {
        while (c.moveToNext()) add(PendingReminder(c.string("id"), c.string("alarm_key"), c.string("item_id"),
            c.stringOrNull("occurrence_id"), c.getLong(c.getColumnIndexOrThrow("original_due_at")),
            c.getLong(c.getColumnIndexOrThrow("scheduled_at")), c.getLong(c.getColumnIndexOrThrow("next_attempt_at")),
            c.getInt(c.getColumnIndexOrThrow("total_count")),
            c.getInt(c.getColumnIndexOrThrow("delivered_count")),
            c.getLong(c.getColumnIndexOrThrow("interval_ms")),
            c.getColumnIndexOrThrow("posted_at").let { if (c.isNull(it)) null else c.getLong(it) }))
    } }

    override fun recordSuccess(id: String, deliveredAt: Long) {
        db.execSQL(
            """UPDATE reminder_deliveries SET delivered_count=delivered_count+1, posted_at=?,
               next_attempt_at=?+interval_ms,
               status=CASE WHEN delivered_count+1>=total_count THEN 'posted' ELSE 'queued' END,
               reason=NULL WHERE id=? AND status='queued' AND delivered_count<total_count""",
            arrayOf<Any?>(deliveredAt, deliveredAt, id),
        )
    }

    override fun finish(id: String, status: String, reason: String?) {
        db.execSQL("UPDATE reminder_deliveries SET status=?, reason=? WHERE id=? AND status='queued'",
            arrayOf<Any?>(status, reason, id))
    }

    override fun defer(id: String, until: Long, reason: String) {
        db.execSQL("UPDATE reminder_deliveries SET next_attempt_at=?, reason=? WHERE id=? AND status='queued'",
            arrayOf<Any?>(until, reason, id))
    }

    /** Acknowledge only this scheduled series; the task itself remains unfinished. */
    fun acknowledge(deliveryId: String): Boolean {
        db.execSQL("""UPDATE reminder_deliveries SET status='cancelled', reason='acknowledged'
            WHERE id=? AND status IN ('queued','posted')""", arrayOf<Any?>(deliveryId))
        return db.query("SELECT changes()").use { it.moveToFirst() && it.getInt(0) == 1 }
    }
}
