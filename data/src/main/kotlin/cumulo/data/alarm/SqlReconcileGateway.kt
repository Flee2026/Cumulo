package cumulo.data.alarm

import android.app.AlarmManager
import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.Instant
import java.time.ZoneId
import cumulo.core.model.Schedule
import cumulo.core.model.ScheduleStatus
import cumulo.core.scheduling.AlarmKind
import cumulo.core.scheduling.AlarmLease
import cumulo.core.scheduling.DatedReminderOccurrence
import cumulo.core.scheduling.ItemAlarmIds
import cumulo.core.scheduling.LeaseRetention
import cumulo.core.scheduling.LeaseState
import cumulo.core.scheduling.ReconcileAction
import cumulo.core.scheduling.ReconcileGateway
import cumulo.core.scheduling.ReminderOccurrence
import cumulo.core.scheduling.RepeatSpec
import cumulo.core.scheduling.SnoozedLease
import cumulo.core.scheduling.TimedItem
import cumulo.data.CumuloDatabase
import cumulo.data.repo.stringOrNull
import cumulo.data.repo.SettingsRepository

/**
 * T29：`ReconcileGateway` 的 SQL 实现。
 *
 * ### 列名一律来自 `data/src/main/assets/db/migrations/0001..0011_*.sql`
 *
 * `android_alarms.state` 的 CHECK 只允许 `scheduled | fired | cancelled`，
 * **没有 `failed`**。注册失败因此用 `cancelled` 表达——它同样"不占预算"，
 * 是唯一能把失败租约从活跃集合里摘出去的既有取值。
 *
 * ### `canUseExactAlarms()` 的平台调用留在这里
 *
 * 契约层（core）只声明布尔问答，`AlarmManager` 只在 `:data` 出现。
 */
class SqlReconcileGateway(
    private val context: Context,
    database: SupportSQLiteDatabase? = null,
) : ReconcileGateway {

    /**
     * 与 `MainActivity` 同样的"开一次"策略：连接级 PRAGMA（WAL / foreign_keys）
     * 在 `CumuloDatabase.open` 内设置，每个连接各自生效。
     * `lazy` 让打开推迟到真正用到时（Worker 的 IO 线程），不在构造期阻塞。
     */
    private val db: SupportSQLiteDatabase by lazy { database ?: CumuloDatabase.open(context) }

    override fun loadSchedules(): List<Schedule> {
        val out = ArrayList<Schedule>()
        db.query("SELECT * FROM schedules", emptyArray()).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iItemId = c.getColumnIndexOrThrow("item_id")
            val iStartLocal = c.getColumnIndexOrThrow("start_local")
            val iAnchorTz = c.getColumnIndexOrThrow("anchor_tz")
            val iReminder = c.getColumnIndexOrThrow("reminder_offset_min")
            val iStatus = c.getColumnIndexOrThrow("status")
            val iVersion = c.getColumnIndexOrThrow("version")
            val iOwnerId = c.getColumnIndexOrThrow("owner_id")
            val iRepeatYears = c.getColumnIndexOrThrow("repeat_years")
            val iRepeatMonths = c.getColumnIndexOrThrow("repeat_months")
            val iRepeatDays = c.getColumnIndexOrThrow("repeat_days")
            val iRepeatWeekdays = c.getColumnIndexOrThrow("repeat_weekdays")
            val iRepeatMonthdays = c.getColumnIndexOrThrow("repeat_monthdays")
            val iRepeatYearmonths = c.getColumnIndexOrThrow("repeat_yearmonths")
            while (c.moveToNext()) {
                out += Schedule(
                    id = c.getString(iId),
                    itemId = c.getString(iItemId),
                    startLocal = c.getString(iStartLocal),
                    anchorTz = c.getString(iAnchorTz),
                    repeat = RepeatSpec.of(
                        years = c.getInt(iRepeatYears),
                        months = c.getInt(iRepeatMonths),
                        days = c.getInt(iRepeatDays),
                        weekdaysCsv = c.stringOrNull(iRepeatWeekdays),
                        monthDaysCsv = c.stringOrNull(iRepeatMonthdays),
                        yearMonthsCsv = c.stringOrNull(iRepeatYearmonths),
                    ),
                    reminderOffsetMin = c.getInt(iReminder),
                    // ⚠ 不能用 `valueOf`：库里若出现未知字面量（手改库、跨版本残留），
                    // `valueOf` 抛 IllegalArgumentException 会让**整次对账崩掉**，
                    // 于是所有排期的闹钟都不再被维护。降级成 ACTIVE 更安全：
                    // 它至多让那条排期多响一次，而崩溃的代价是全部失效。
                    status = runCatching { ScheduleStatus.valueOf(c.getString(iStatus).uppercase()) }
                        .getOrDefault(ScheduleStatus.ACTIVE),
                    version = c.getInt(iVersion),
                    ownerId = c.getString(iOwnerId),
                )
            }
        }
        return out
    }

    override fun loadLeases(): List<AlarmLease> {
        val out = ArrayList<AlarmLease>()
        db.query(
            "SELECT id, schedule_id, occurrence_id, at_ms, kind, state FROM android_alarms",
            emptyArray(),
        ).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iScheduleId = c.getColumnIndexOrThrow("schedule_id")
            val iOccurrenceId = c.getColumnIndexOrThrow("occurrence_id")
            val iAtMs = c.getColumnIndexOrThrow("at_ms")
            val iKind = c.getColumnIndexOrThrow("kind")
            val iState = c.getColumnIndexOrThrow("state")
            while (c.moveToNext()) {
                out += AlarmLease(
                    id = c.getLong(iId),
                    scheduleId = c.stringOrNull(iScheduleId),
                    occurrenceId = c.getString(iOccurrenceId),
                    atMs = c.getLong(iAtMs),
                    kind = if (c.getString(iKind) == "exact") AlarmKind.EXACT else AlarmKind.WINDOW,
                    state = when (c.getString(iState)) {
                        "scheduled" -> LeaseState.SCHEDULED
                        "fired" -> LeaseState.FIRED
                        else -> LeaseState.CANCELLED
                    },
                )
            }
        }
        return out
    }

    /**
     * `ordinal` 基线 = 该 Schedule 已生成过的实例数。
     *
     * 用 `occurrences` 行数而非 `MAX(ordinal)+1`：归档/错过的实例仍占着 ordinal
     * （O-3 永不重排），行数才是"已分配过的序号个数"的准确口径。
     */
    override fun ordinalBaseOf(scheduleId: String): Int {
        db.query(
            "SELECT COUNT(*) FROM occurrences WHERE schedule_id = ?",
            arrayOf(scheduleId),
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    /**
     * 读「稍后」租约（FR-SCH-11）。
     *
     * ### 为什么必须从 `occurrences` 出发做 JOIN
     *
     * `snooze_until_utc` 在 `occurrences` 上，而 `schedule_id` 在 `schedules` 上；
     * 只按 `occurrences.schedule_id` 也能拿到，但那要求 `schedule_id` 有值——
     * 而它是 `NOT NULL REFERENCES schedules(id)`，走 JOIN 与直接取等价。
     * 选 JOIN 是为了在同一处把"实例已终态"的过滤一起做掉。
     *
     * 只取非终态：已完成 / 已跳过 / 已错过的实例不该再被推后注册闹钟。
     * 它们的 `snooze_until_utc` 是历史残留（用户点过稍后、随后又处理掉了），
     * 不过滤的话这里会给一个 `done` 的实例重新注册提醒。
     */
    override fun loadSnoozes(): List<SnoozedLease> {
        val out = ArrayList<SnoozedLease>()
        db.query(
            """SELECT o.schedule_id AS schedule_id, o.id AS id, o.snooze_until_utc AS until_utc
                 FROM occurrences o
                WHERE o.snooze_until_utc IS NOT NULL
                  AND o.status IN ('pending','triggered')
                ORDER BY o.snooze_until_utc""".trimIndent(),
            emptyArray(),
        ).use { c ->
            val iScheduleId = c.getColumnIndexOrThrow("schedule_id")
            val iId = c.getColumnIndexOrThrow("id")
            val iUntil = c.getColumnIndexOrThrow("until_utc")
            while (c.moveToNext()) {
                out += SnoozedLease(
                    scheduleId = c.getString(iScheduleId),
                    occurrenceId = c.getString(iId),
                    atMs = c.getLong(iUntil),
                )
            }
        }
        return out
    }

    /**
     * 带日期+时刻、没有 schedule 的一次性待办。
     *
     * 只认顶层 todo：习惯有 `schedules` 行、子任务没有独立提醒；
     * 已删除/已完成/已跳过的条目也不再注册。`due_second` 由 V4 迁移保证
     * “有时刻就有秒”，这里仍按空值 0 容错。
     */
    override fun loadTimedItems(): List<TimedItem> {
        val zone = runCatching { ZoneId.of(SettingsRepository(db).timezone()) }
            .getOrDefault(ZoneId.systemDefault())
        val out = ArrayList<TimedItem>()
        db.query(
            """SELECT i.id, i.due_date, i.due_minute, i.due_second
                 FROM items i
                WHERE i.kind = 'task' AND i.task_subtype = 'todo'
                  AND i.parent_id IS NULL
                  AND i.due_date IS NOT NULL AND i.due_minute IS NOT NULL
                  AND i.status = 'pending' AND i.deleted_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM schedules s WHERE s.item_id = i.id)""".trimIndent(),
            emptyArray(),
        ).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iDate = c.getColumnIndexOrThrow("due_date")
            val iMinute = c.getColumnIndexOrThrow("due_minute")
            val iSecond = c.getColumnIndexOrThrow("due_second")
            while (c.moveToNext()) {
                val date = runCatching { java.time.LocalDate.parse(c.getString(iDate)) }
                    .getOrNull() ?: continue
                val minute = c.getInt(iMinute)
                val second = if (c.isNull(iSecond)) 0 else c.getInt(iSecond)
                val atMs = date.atStartOfDay(zone)
                    .plusMinutes(minute.toLong())
                    .plusSeconds(second.toLong())
                    .toInstant()
                    .toEpochMilli()
                out += TimedItem(
                    itemId = c.getString(iId),
                    atMs = atMs,
                    localDate = date.toString(),
                    localMinute = minute,
                )
            }
        }
        return out
    }

    override fun canUseExactAlarms(): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return am.canScheduleExactAlarms()
    }

    /**
     * 设备时区。系统锚点按它的**本地 00:00**注册。
     *
     * 原先这里返回的是可配置的日界小时（默认 04:00）。那个设置项已删除，
     * 日界固定 00:00，于是"读用户设置"退化成"读时区"——
     * 但**不能**顺手改成写死一个常量：锚点时刻必须跟着用户所在时区走，
     * 否则用户改了系统时区之后，"每天对账"会在本地时间的某个奇怪小时触发。
     */
    override fun zoneId(): String = SettingsRepository(db).timezone()

    override fun commit(actions: List<ReconcileAction>): Boolean {
        db.beginTransaction()
        return try {
            // 实例的本地日期/分钟要按所属 Schedule 的 anchor_tz 计算，
            // 先一次性建表，避免逐条 Register 回查（N+1）。
            val anchorTzOf = anchorTzBySchedule()
            for (a in actions) when (a) {
                // Cancel 先于 Register 生效（plan 里 Cancel 也排在 Register 之前）：
                // 同一 Schedule 的旧活跃行转 cancelled 后，部分唯一索引才允许插入新的 scheduled 行。
                is ReconcileAction.Cancel -> db.execSQL(
                    "UPDATE android_alarms SET state = 'cancelled' WHERE id = ? AND state = 'scheduled'",
                    arrayOf(a.leaseId),
                )

                is ReconcileAction.Register -> {
                    // The OS already holds this ID; never change it during persistence.
                    db.execSQL(
                        """INSERT INTO android_alarms
                           (owner_id, schedule_id, occurrence_id, at_ms, kind, state)
                           VALUES ('local', ?, ?, ?, ?, 'scheduled')""",
                        arrayOf<Any?>(a.scheduleId, a.occurrenceId, a.atMs, kindToDb(a.kind)),
                    )
                    // 闹钟行必须与实例行同事务物化：occurrences 是提醒链路的真相源
                    // （通知目标、今日排期、ordinal 基线、snooze 全部读它），
                    // 缺一行则整条链路在真机上是死路，但 DB 与日志都看不出异常。
                    materializeOccurrence(a, anchorTzOf)
                }

                is ReconcileAction.RegisterItem -> db.execSQL(
                    """INSERT INTO android_alarms
                       (owner_id, schedule_id, occurrence_id, at_ms, kind, state)
                       VALUES ('local', NULL, ?, ?, ?, 'scheduled')""",
                    arrayOf<Any?>(
                        ItemAlarmIds.of(a.itemId), a.atMs, kindToDb(a.kind),
                    ),
                )

                is ReconcileAction.CancelItem -> db.execSQL(
                    "UPDATE android_alarms SET state = 'cancelled' WHERE id = ? AND state = 'scheduled'",
                    arrayOf(a.leaseId),
                )
            }
            db.setTransactionSuccessful()
            true
        } catch (e: Exception) {
            // 事务整体回滚，由 endTransaction 完成；返回失败让上层据此重试
            false
        } finally {
            db.endTransaction()
        }
    }

    override fun occurrenceAt(scheduleId: String, atMs: Long): ReminderOccurrence? =
        db.query(
            "SELECT id, status FROM occurrences WHERE schedule_id = ? AND due_at_utc = ? " +
                "ORDER BY ordinal LIMIT 1",
            arrayOf<Any?>(scheduleId, atMs),
        ).use { c ->
            if (!c.moveToFirst()) null else {
                val status = c.getString(1)
                ReminderOccurrence(c.getString(0), status == "pending" || status == "triggered")
            }
        }

    override fun occurrenceOnDate(scheduleId: String, localDate: String): DatedReminderOccurrence? =
        db.query(
            "SELECT id, due_at_utc, status FROM occurrences WHERE schedule_id = ? AND local_date = ? " +
                "ORDER BY ordinal LIMIT 1",
            arrayOf(scheduleId, localDate),
        ).use { c ->
            if (!c.moveToFirst()) null else DatedReminderOccurrence(
                c.getString(0), c.getLong(1), c.getString(2) in setOf("pending", "triggered"),
            )
        }

    /** schedule_id → anchor_tz，供实例的本地日期/分钟投影使用。 */
    private fun anchorTzBySchedule(): Map<String, String> {
        val out = HashMap<String, String>()
        db.query("SELECT id, anchor_tz FROM schedules", emptyArray()).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iTz = c.getColumnIndexOrThrow("anchor_tz")
            while (c.moveToNext()) out[c.getString(iId)] = c.getString(iTz)
        }
        return out
    }

    /**
     * 物化 Register 对应的实例行。
     *
     * ### 必须同时写 `local_date` / `local_minute`
     *
     * 时间线、日历圆点、通知直达、`ordinal` 基线全部读 `occurrences`，而它们的
     * 两个关键列在 V2 才加上（V2 §8）。只写 `due_at_utc` 的后果是真机上的两处失效：
     * ① 习惯实例 `local_date = ''` → 当天时间线查不到它，新建习惯后"哪都没有"；
     * ② `local_minute` 缺省 0 → 一旦被读出来就显示 00:00，与真实时刻不符。
     *
     * 所以本地投影必须**与 UTC 同一次写入**：`due_at_utc` 是发生时刻，
     * `local_date`/`local_minute` 是显示与分日依据，两者指向同一时刻。
     *
     * ### 已生成实例只复用，不按提醒时刻改写
     *
     * 拖动或编辑已显式更新发生项；对账仅首次生成实例。稍后提醒使用原实例 ID，
     * 但 `a.atMs` 可以跨到另一天：它只属于闹钟租约，不能覆盖原发生日期或时刻，
     * 否则昨天的稍后提醒会占住今天的重复日期，让今天的正常实例不再生成。
     * 同样保留原状态，已处理实例不能被注册动作复活。
     */
    private fun materializeOccurrence(
        a: ReconcileAction.Register,
        anchorTzOf: Map<String, String>,
    ) {
        val scheduleId = a.scheduleId ?: return
        val ordinal = a.occurrenceId.substringAfterLast('#').toIntOrNull() ?: return
        val tz = anchorTzOf[scheduleId] ?: return
        val zone = runCatching { ZoneId.of(tz) }.getOrNull() ?: return
        val zdt = Instant.ofEpochMilli(a.atMs).atZone(zone)
        val localDate = zdt.toLocalDate().toString()
        val localMinute = zdt.hour * 60 + zdt.minute
        db.execSQL(
            """INSERT INTO occurrences
               (owner_id, id, schedule_id, ordinal, due_at_utc,
                local_date, local_minute, status)
               VALUES ('local', ?, ?, ?, ?, ?, ?, 'pending')
               ON CONFLICT(schedule_id, ordinal) DO NOTHING""",
            arrayOf<Any?>(
                a.occurrenceId, scheduleId, ordinal, a.atMs, localDate, localMinute,
            ),
        )
    }

    /**
     * 注册失败的租约标成 `cancelled`。
     *
     * ### 为什么是 `cancelled` 而不是 `failed`
     *
     * DDL 的 CHECK 只有 `scheduled | fired | cancelled`。加 `failed` 需要重建整张表
     * （SQLite 不能改 CHECK）并新增迁移，代价与收益不成比例；而 `cancelled`
     * 同样属于"非活跃租约"，能把这些行从 `scheduled` 集合里摘出去——
     * 若留着 `scheduled`，DB 会谎称"这条已注册"，正是要防的那种静默失真。
     */
    override fun markFailed(occurrenceIds: List<String>) {
        if (occurrenceIds.isEmpty()) return
        db.beginTransaction()
        try {
            for (id in occurrenceIds) {
                db.execSQL(
                    "UPDATE android_alarms SET state = 'cancelled' WHERE occurrence_id = ? AND state = 'scheduled'",
                    arrayOf(id),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * 清理长期失效租约（保留窗口见 `docs/DESIGN.md` 的「刻意的取舍」）。
     *
     * 判定只在 [LeaseRetention.staleLeaseIds]：只认 `cancelled`。`scheduled`
     * 是对账消费的状态；`fired` 保留作触发审计。成功通知额度由
     * `reminder_deliveries` 记录，本方法不清理投递记录。
     *
     * 按主键 id 批量删而不是 `WHERE state = ...`：判定与删除共用同一份结果，
     * 不会出现「内存说该删、SQL 多删了一行」的漂移；一批最多 [DELETE_BATCH_SIZE]
     * 个变量，远低于 SQLite 的变量上限。
     */
    override fun pruneStaleLeases(leases: List<AlarmLease>, cutoffUtcMs: Long): Int {
        val staleIds = LeaseRetention.staleLeaseIds(leases, cutoffUtcMs)
        if (staleIds.isEmpty()) return 0
        return deleteStaleLeases(db, staleIds)
    }

    private fun kindToDb(kind: AlarmKind): String =
        if (kind == AlarmKind.EXACT) "exact" else "window"
}

/** 一批 DELETE 的 id 上限：留足余量，避免长年积累的失效行撞上 SQLite 变量上限。 */
private const val DELETE_BATCH_SIZE = 500

/**
 * 同一事务里批量删除失效租约，返回删除行数。
 *
 * 失败时 `setTransactionSuccessful()` 不会被调用，`endTransaction()` 因此回滚
 * 全部批次；返回 0 让整次对账照常进行——清理是维护动作，不该让它拖垮提醒注册。
 * 单独抽出来是为了让 JVM 单测能注入一个假的 [SupportSQLiteDatabase] 验证事务边界。
 */
internal fun deleteStaleLeases(db: SupportSQLiteDatabase, staleIds: List<Long>): Int {
    if (staleIds.isEmpty()) return 0
    db.beginTransaction()
    return try {
        var deleted = 0
        for (batch in staleIds.chunked(DELETE_BATCH_SIZE)) {
            val placeholders = batch.joinToString(",") { "?" }
            deleted += db.delete("android_alarms", "id IN ($placeholders)", batch.toTypedArray())
        }
        db.setTransactionSuccessful()
        deleted
    } catch (_: Exception) {
        0
    } finally {
        db.endTransaction()
    }
}

