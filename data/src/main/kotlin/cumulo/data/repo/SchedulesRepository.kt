package cumulo.data.repo

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.model.Schedule
import cumulo.core.model.ScheduleStatus
import cumulo.core.scheduling.RepeatSpec

/** SQLite 单条语句的绑定参数上限通常为 999；留出余量。 */
private const val BIND_BATCH = 500

/**
 * `schedules` 的读写。
 *
 * 只有**会重复**的习惯才有排期。一次性任务的时刻在 `items.due_minute` 上，
 * 不进这里——理由见 `cumulo.core.model.Item` 的类注释。
 *
 * ### 重复规则是单独字段，不是 RRULE 一列
 *
 * RRULE 已随 V3 删除（`FREQ` 只能有一个，表达不了并集）。这些字段直接展开
 * [RepeatSpec] 的三个间隔和选择器。
 * 写进库的是 `MO,WE,FR` / `1,15` 这样的文本，**顺序由 [RepeatSpec] 排好**，
 * 所以同一个规则两次写库得到同样的字节——否则"导入前后比对"会误判成数据变了。
 */
class SchedulesRepository(private val db: SupportSQLiteDatabase) {

    fun byItem(itemId: String): Schedule? =
        db.query("SELECT * FROM schedules WHERE item_id = ?", arrayOf(itemId)).use { c ->
            if (c.moveToNext()) read(c) else null
        }

    fun byId(id: String): Schedule? =
        db.query("SELECT * FROM schedules WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToNext()) read(c) else null
        }

    /** 批量把排期 id 映射到条目 id；超过 SQLite 绑定上限时分批。 */
    fun itemIdsOf(scheduleIds: Collection<String>): Map<String, String> {
        if (scheduleIds.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>(scheduleIds.size)
        for (chunk in scheduleIds.distinct().chunked(BIND_BATCH)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.query(
                "SELECT id, item_id FROM schedules WHERE id IN ($placeholders)",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
            }
        }
        return out
    }

    /** 某个 item 的重复规则，供导出与"新建"时预填。`null` = 无排期。 */
    fun repeatOf(itemId: String): RepeatSpec? = byItem(itemId)?.repeat

    fun upsert(schedule: Schedule) {
        val r = schedule.repeat
        db.execSQL(
            """
            INSERT INTO schedules (id, item_id, start_local, anchor_tz,
                                  repeat_years, repeat_months, repeat_days,
                                  repeat_weekdays, repeat_monthdays, repeat_yearmonths,
                                  reminder_offset_min, status, version, owner_id)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,1,?)
            ON CONFLICT(id) DO UPDATE SET
                start_local = excluded.start_local,
                anchor_tz = excluded.anchor_tz,
                repeat_years = excluded.repeat_years,
                repeat_months = excluded.repeat_months,
                repeat_days = excluded.repeat_days,
                repeat_weekdays = excluded.repeat_weekdays,
                repeat_monthdays = excluded.repeat_monthdays,
                repeat_yearmonths = excluded.repeat_yearmonths,
                reminder_offset_min = excluded.reminder_offset_min,
                status = excluded.status,
                version = schedules.version + 1
            """.trimIndent(),
            arrayOf<Any?>(
                schedule.id, schedule.itemId, schedule.startLocal, schedule.anchorTz,
                r.years, r.months, r.days,
                RepeatSpec.weekdaysCsv(r.weekdays), RepeatSpec.monthDaysCsv(r.monthDays),
                RepeatSpec.yearMonthsCsv(r.yearMonths),
                schedule.reminderOffsetMin,
                schedule.status.name.lowercase(), schedule.ownerId,
            ),
        )
    }

    fun delete(id: String): Int = db.delete("schedules", "id = ?", arrayOf(id))

    /**
     * 按**条目**删排期（先删实例，再删排期）。
     *
     * 为什么需要它而不只是 [delete]：排期是按 `item_id` 关联的，而它的 `id`
     * 可以与条目 id 不同（覆盖导入、早期版本建的排期）。只知道条目 id 时，
     * `delete(itemId)` 删不到任何行——而调用方看到的是"操作成功"，库里那条排期还在，
     * 症状是"我把习惯改成不重复了，可它还在每天出现"。
     *
     * 实例必须显式先删，虽然 `ON DELETE CASCADE` 也覆盖了它：
     * `DELETE FROM occurrences` 返回的行数被上层用来判断"删掉了几条排期"，
     * 而级联删除不产生可数的返回值。两条语句都在同一事务里（`deleteSchedule` 锁定
     * `SCHEDULES` + `OCCURRENCES`）。
     */
    fun deleteByItem(itemId: String): Int {
        val ids = ArrayList<String>()
        db.query("SELECT id FROM schedules WHERE item_id = ?", arrayOf(itemId)).use { c ->
            while (c.moveToNext()) ids += c.getString(0)
        }
        for (id in ids) OccurrencesRepository(db).deleteBySchedule(id)
        return db.delete("schedules", "item_id = ?", arrayOf(itemId))
    }

    private fun read(c: android.database.Cursor) = Schedule(
        id = c.string("id"),
        itemId = c.string("item_id"),
        startLocal = c.string("start_local"),
        anchorTz = c.string("anchor_tz"),
        // 五个值缺一不可（V3 里都是 NOT NULL），但单个选择器的**内容**可能是坏的，
        // 那由 RepeatSpec.of 兜住（丢弃坏的选择器而不是拒绝这一行）。
        repeat = RepeatSpec.of(
            years = c.intOrNull("repeat_years"),
            months = c.intOrNull("repeat_months"),
            days = c.intOrNull("repeat_days"),
            weekdaysCsv = c.stringOrNull("repeat_weekdays"),
            monthDaysCsv = c.stringOrNull("repeat_monthdays"),
            yearMonthsCsv = c.stringOrNull("repeat_yearmonths"),
        ),
        reminderOffsetMin = c.intOrNull("reminder_offset_min") ?: 0,
        status = enumOf(c.string("status"), ScheduleStatus.ACTIVE),
        version = c.intOrNull("version") ?: 1,
        ownerId = c.stringOrNull("owner_id") ?: "local",
    )
}