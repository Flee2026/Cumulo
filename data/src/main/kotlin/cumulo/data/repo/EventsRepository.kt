package cumulo.data.repo

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.model.BehaviorEvent
import cumulo.core.model.Deltas
import cumulo.core.model.EventSource
import cumulo.core.model.SubjectKind

/**
 * `behavior_events` 的读取。
 *
 * 写入唯一出口是 `BehaviorSinkImpl.appendEvent`：这里不再保留第二份
 * “追加 + 累加维度总值”的实现，避免两条路径在量化/事务上分岔。
 *
 * ### 只追加，永不 UPDATE / DELETE
 *
 * 状态 = `fold(events ORDER BY seq)`。更正历史只能追加一条反向事件
 * （见 `UndoCompletion`）。这条铁律一旦被破例，整个状态推导就失去可重建性。
 */
class EventsRepository(private val db: SupportSQLiteDatabase) {

    /**
     * 该条目最近一次完成事件。
     *
     * 新完成键形如 `item|date|0|complete:<occurrence|item>:<count>`；
     * 通知动作没有这个前缀（键是确定性哈希），但它的 `source` 是
     * `notification`，因此用 `(完成键前缀 OR 通知来源)` 锁定完成事件。
     * **不能**退回“最近一条任意事件”：撤销事件、旧脏事件会让撤销扣错目标。
     */
    fun latestCompletion(subjectId: String, occurrenceId: String?): BehaviorEvent? {
        val marker = occurrenceId?.let { "complete:$it:" } ?: "complete:item:"
        return db.query(
            "SELECT * FROM behavior_events WHERE subject_id = ?" +
                " AND (idempotency_key LIKE ? OR source = 'notification')" +
                " ORDER BY seq DESC LIMIT 1",
            arrayOf(subjectId, "%|0|$marker%"),
        ).use { c -> if (c.moveToNext()) read(c) else null }
    }

    /** 条目的全部事件数；用作完成 clientOpId 的一部分，避免撤销后重复命中旧键。 */
    fun countOfSubject(subjectId: String): Int =
        db.query(
            "SELECT COUNT(*) FROM behavior_events WHERE subject_id = ?", arrayOf(subjectId),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /**
     * 区间内每天的**完成条目数**（去重 subject）——计划页年度热力图与日历统计用。
     *
     * 先按 `(subject, date)` 求完成减撤销的净值，只保留净值为正的组合，
     * 再按天去重计数：同一天完成后再撤销，这一天就不是"完成日"；
     * 撤销后再次完成则重新计入。只用 `COUNT(DISTINCT subject_id)` 会把
     * 撤销事件本身也算成一次完成，热力图比实际更绿。
     */
    fun completionCountsByDate(from: String, to: String): Map<String, Int> =
        db.query(
            """
            SELECT local_date, COUNT(*) AS n FROM (
                SELECT subject_id, local_date
                  FROM behavior_events
                 WHERE local_date BETWEEN ? AND ?
                   AND subject_kind = 'item'
                 GROUP BY subject_id, local_date
                HAVING SUM(CASE WHEN idempotency_key LIKE '%|undo:%' THEN -1 ELSE 1 END) > 0
            )
             GROUP BY local_date
            """.trimIndent(),
            arrayOf(from, to),
        ).use { c ->
            val out = LinkedHashMap<String, Int>()
            while (c.moveToNext()) out[c.getString(0)] = c.getInt(1)
            out
        }

    /**
     * 从 `from` 起，每个条目**完成过的本地日期集合**。
     *
     * 与 [completionCountsByDate] 同一口径：完成减撤销，净值为正才算完成。
     * 习惯页的连续天数直接读它，撤销今天的那一次后必须回到 0，
     * 不能因为撤销事件也带 `local_date` 就把今天继续算成打卡日。
     *
     * 按 subject 分组而不是逐条查询：习惯列表一次要算全部行，
     * 逐条查是 N 次全表扫。
     */
    fun datesBySubject(from: String): Map<String, Set<String>> =
        db.query(
            """
            SELECT subject_id, local_date FROM behavior_events
             WHERE local_date >= ?
               AND subject_kind = 'item'
             GROUP BY subject_id, local_date
            HAVING SUM(CASE WHEN idempotency_key LIKE '%|undo:%' THEN -1 ELSE 1 END) > 0
             ORDER BY subject_id, local_date
            """.trimIndent(),
            arrayOf(from),
        ).use { c ->
            val out = LinkedHashMap<String, MutableSet<String>>()
            while (c.moveToNext()) {
                out.getOrPut(c.getString(0)) { LinkedHashSet() } += c.getString(1)
            }
            out
        }

    private fun read(c: android.database.Cursor) = BehaviorEvent(
        id = c.string("id"),
        seq = c.longOrNull("seq") ?: 0L,
        occurredAt = c.longOrNull("occurred_at") ?: 0L,
        recordedAt = c.longOrNull("recorded_at") ?: 0L,
        tzName = c.string("tz_name"),
        localDate = c.string("local_date"),
        source = enumOf(c.string("source"), EventSource.USER),
        subjectKind = enumOf(c.string("subject_kind"), SubjectKind.ITEM),
        subjectId = c.string("subject_id"),
        deltas = Deltas.decode(c.stringOrNull("deltas")),
        idempotencyKey = c.string("idempotency_key"),
        ownerId = c.stringOrNull("owner_id") ?: "local",
    )
}
