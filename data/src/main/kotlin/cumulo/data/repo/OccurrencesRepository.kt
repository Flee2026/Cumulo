package cumulo.data.repo

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.model.Occurrence
import cumulo.core.model.OccurrenceStatus

/**
 * `occurrences` 的读取与触发标记。
 *
 * ### 为什么通知侧要按 id 重新读库
 *
 * 闹钟 Intent 只携带 `occurrence_id`。触发时这一行可能已经变了
 * ——条目被改名、换维度，甚至被级联删除。这里按 id 查当前值，
 * 而不是相信闹钟设置那一刻的快照。
 *
 * ### 为什么不再有 `triggered` 中间态
 *
 * 它原本只服务于日结去区分"响过等处理"与"还没到点"，而日结汇总表已删除。
 * 保留它只会让每个读取点都要多判一次状态，而两种情况在时间线上的表现完全相同。
 */
class OccurrencesRepository(private val db: SupportSQLiteDatabase) {

    /**
     * 通知所需的目标信息。`itemId` / `itemTitle` 可能为空
     * （系统锚点 `schedule_id IS NULL`，或条目已删）。
     *
     * `localDate` / `localMinute` 是"点通知本体直达具体时刻"的依据：
     * 通知点开的页面要选中这一天、滚到这一刻。
     */
    data class NotificationTarget(
        val occurrenceId: String,
        val itemId: String?,
        val itemTitle: String?,
        val snoozeUntilUtc: Long?,
        val localDate: String?,
        val localMinute: Int?,
    )

    /**
     * 区间内每天的**计划实例数**（不论状态）——日历上"这一天有几件事"用它。
     *
     * 只数计划（所有已物化实例），不数完成：完成率在 [statusByItem] 里。
     * 用实例而不是日程条目：习惯的"计划"落在每一天的实例上，条目行没有日期。
     */
    fun countsByDate(from: String, to: String): Map<String, Int> =
        db.query(
            "SELECT local_date, COUNT(*) AS n FROM occurrences" +
                " WHERE local_date BETWEEN ? AND ? GROUP BY local_date",
            arrayOf(from, to),
        ).use { c ->
            val out = LinkedHashMap<String, Int>()
            while (c.moveToNext()) out[c.getString(0)] = c.getInt(1)
            out
        }

    /**
     * 区间内每个条目的 `(已完成, 计划总数)`——习惯页「本周 x/y」与「本月完成率」用它。
     *
     * 按 `schedules.item_id` 归组，而不是按实例 id：用户看的是"这条习惯本周做了几次"。
     * `done` 只数 `status = 'done'`；`missed` / `dismissed` 都不算完成。
     */
    fun statusByItem(from: String, to: String): Map<String, Pair<Int, Int>> =
        db.query(
            """
            SELECT s.item_id AS item_id,
                   SUM(CASE WHEN o.status = 'done' THEN 1 ELSE 0 END) AS done_n,
                   COUNT(*) AS total_n
              FROM occurrences o
              JOIN schedules s ON s.id = o.schedule_id
             WHERE o.local_date BETWEEN ? AND ?
             GROUP BY s.item_id
            """.trimIndent(),
            arrayOf(from, to),
        ).use { c ->
            val out = LinkedHashMap<String, Pair<Int, Int>>()
            while (c.moveToNext()) {
                out[c.getString(0)] = c.getInt(1) to c.getInt(2)
            }
            out
        }

    fun byId(id: String): Occurrence? =
        db.query("SELECT * FROM occurrences WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToNext()) read(c) else null
        }

    /** 某天的习惯实例，按时刻升序——时间线渲染顺序即这个顺序。 */
    fun onDate(localDate: String): List<Occurrence> =
        db.query(
            "SELECT * FROM occurrences WHERE local_date = ? ORDER BY local_minute, id",
            arrayOf(localDate),
        ).use { c ->
            val out = ArrayList<Occurrence>()
            while (c.moveToNext()) out += read(c)
            out
        }

    /** 写一行实例；展示文本在读取边界按 `local_date`/`local_minute` 生成。 */
    fun upsert(occurrence: Occurrence) {
        db.execSQL(
            """
            INSERT INTO occurrences (id, schedule_id, ordinal, due_at_utc,
                                     local_date, local_minute, status, snooze_until_utc,
                                     last_action_at, notification_id, owner_id)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(id) DO UPDATE SET
                due_at_utc = excluded.due_at_utc,
                local_date = excluded.local_date,
                local_minute = excluded.local_minute,
                status = excluded.status,
                snooze_until_utc = excluded.snooze_until_utc,
                last_action_at = excluded.last_action_at,
                notification_id = excluded.notification_id
            """.trimIndent(),
            arrayOf<Any?>(
                occurrence.id, occurrence.scheduleId, occurrence.ordinal, occurrence.dueAtUtc,
                occurrence.localDate, occurrence.localMinute,
                occurrence.status.name.lowercase(), occurrence.snoozeUntilUtc,
                occurrence.lastActionAt, occurrence.notificationId, occurrence.ownerId,
            ),
        )
    }

    /** 某排期下**还没发生**的实例（改时刻时整体重算用）。 */
    fun pendingOf(scheduleId: String): List<Occurrence> =
        db.query(
            "SELECT * FROM occurrences WHERE schedule_id = ? AND status = 'pending'" +
                " ORDER BY ordinal",
            arrayOf(scheduleId),
        ).use { c ->
            val out = ArrayList<Occurrence>()
            while (c.moveToNext()) out += read(c)
            out
        }

    fun setStatus(id: String, status: OccurrenceStatus, atMs: Long? = null) {
        db.execSQL(
            "UPDATE occurrences SET status = ?, last_action_at = COALESCE(?, last_action_at) WHERE id = ?",
            arrayOf<Any?>(status.name.lowercase(), atMs, id),
        )
    }

    /**
     * 拖动改时刻。**只改这一次**：同时更新 `due_at_utc` 与它的本地投影，
     * 两者必须一起改——只改一个会让"按本地分钟排序"与"按 UTC 触发"指向不同的时刻。
     */
    fun setDue(
        id: String,
        dueAtUtc: Long,
        localDate: String,
        localMinute: Int,
    ) {
        require(localMinute in 0..1439) { "minute 越界: $localMinute" }
        db.execSQL(
            "UPDATE occurrences SET due_at_utc = ?, local_date = ?, local_minute = ? WHERE id = ?",
            arrayOf<Any?>(dueAtUtc, localDate, localMinute, id),
        )
    }

    fun snooze(id: String, untilUtc: Long) {
        db.execSQL("UPDATE occurrences SET snooze_until_utc = ? WHERE id = ?", arrayOf<Any?>(untilUtc, id))
    }

    /** 只投递仍待处理、条目有效且与当前租约时刻一致的实例。 */
    fun notificationTargetOf(occurrenceId: String): NotificationTarget? =
        db.query(
            """
            SELECT s.item_id AS item_id,
                   i.title    AS title,
                   o.snooze_until_utc AS snooze_until_utc,
                   o.local_date AS local_date,
                   o.local_minute AS local_minute
              FROM occurrences o
              JOIN schedules s ON s.id = o.schedule_id
              JOIN items     i ON i.id = s.item_id
             WHERE o.id = ?
               AND o.status IN ('pending','triggered')
               AND s.status = 'active' AND i.deleted_at IS NULL
               AND EXISTS (
                   SELECT 1 FROM android_alarms a
                    WHERE a.occurrence_id = o.id AND a.state = 'scheduled'
                      AND a.at_ms = COALESCE(o.snooze_until_utc, o.due_at_utc)
                      AND a.at_ms <= ?
               )
            """.trimIndent(),
            arrayOf<Any?>(occurrenceId, System.currentTimeMillis()),
        ).use { c ->
            if (!c.moveToNext()) return null
            return NotificationTarget(
                occurrenceId = occurrenceId,
                itemId = c.stringOrNull("item_id"),
                itemTitle = c.stringOrNull("title"),
                snoozeUntilUtc = c.longOrNull("snooze_until_utc"),
                localDate = c.stringOrNull("local_date"),
                localMinute = c.intOrNull("local_minute"),
            )
        }

    fun hasScheduledLeaseAt(occurrenceId: String, atMs: Long): Boolean =
        db.query(
            "SELECT 1 FROM android_alarms WHERE occurrence_id = ? AND at_ms = ? AND state = 'scheduled' LIMIT 1",
            arrayOf<Any?>(occurrenceId, atMs),
        ).use { it.moveToFirst() }

    /**
     * 闹钟触发后把该实例的活跃租约标成 `fired`（已触发，审计残留、不占预算）。
     *
     * 只动 `scheduled` 行：重复触发（窗口型闹钟）不会把已取消的行改回 `fired`。
     *
     * 通知额度独立记录在 reminder_deliveries，只计成功发布，不计闹钟触发。
     */
    fun markLeaseFired(occurrenceId: String) {
        db.execSQL(
            "UPDATE android_alarms SET state = 'fired'" +
                " WHERE occurrence_id = ? AND state = 'scheduled'",
            arrayOf<Any?>(occurrenceId),
        )
    }

    fun deleteBySchedule(scheduleId: String): Int =
        db.delete("occurrences", "schedule_id = ?", arrayOf(scheduleId))

    private fun read(c: android.database.Cursor) = Occurrence(
        id = c.string("id"),
        scheduleId = c.string("schedule_id"),
        ordinal = c.intOrNull("ordinal") ?: 0,
        dueAtUtc = c.longOrNull("due_at_utc") ?: 0L,
        localDate = c.stringOrNull("local_date").orEmpty(),
        localMinute = c.intOrNull("local_minute") ?: 0,
        status = enumOf(c.string("status"), OccurrenceStatus.PENDING),
        snoozeUntilUtc = c.longOrNull("snooze_until_utc"),
        lastActionAt = c.longOrNull("last_action_at"),
        notificationId = c.intOrNull("notification_id"),
        ownerId = c.stringOrNull("owner_id") ?: "local",
    )
}
