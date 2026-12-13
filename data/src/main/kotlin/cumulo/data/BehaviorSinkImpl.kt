package cumulo.data

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.command.ClearAll
import cumulo.core.command.AdjustDimension
import cumulo.core.command.Command
import cumulo.core.command.CompleteBubble
import cumulo.core.command.DeleteItem
import cumulo.core.command.DismissOccurrence
import cumulo.core.command.ImportMarkdown
import cumulo.core.command.PurgeTrash
import cumulo.core.command.PurgeTrashRoots
import cumulo.core.command.RescheduleOccurrence
import cumulo.core.command.ResetToDefaults
import cumulo.core.command.RestoreItem
import cumulo.core.command.SkipBubble
import cumulo.core.command.SetCompletionState
import cumulo.core.command.SnoozeOccurrence
import cumulo.core.command.UndoCompletion
import cumulo.core.command.UpsertItem
import cumulo.core.model.IdempotencyKey
import cumulo.core.model.BehaviorEvent
import cumulo.core.model.Deltas
import cumulo.core.model.EventSource
import cumulo.core.model.ItemStatus
import cumulo.core.model.OccurrenceStatus
import cumulo.core.model.SubjectKind
import cumulo.core.rules.Constants
import cumulo.core.rules.DimensionValue
import cumulo.core.scheduling.ItemAlarmIds
import cumulo.core.scheduling.WallTime
import cumulo.core.scheduling.resolveWall
import cumulo.core.time.LocalDateResolver
import cumulo.core.transaction.BehaviorSink
import cumulo.core.transaction.TxStep
import cumulo.data.repo.ItemsRepository
import cumulo.data.repo.OccurrencesRepository


/**
 * 唯一的落库出口。**所有写入都必须经这里**，不得绕过。
 *
 * ### 为什么只有一条路径
 *
 * 每个命令各自实现一遍幂等键、`seq` 分配、累计值刷新，等于有三份"同一件事"。
 * 三份实现里总有一份先被改坏，而症状要等到数据分岔才显现——
 * 那时已经无法判断哪一份是对的。收敛到一个出口之后，
 * "顺序对不对"只需在一处验证。
 *
 * ### 为什么这个类**不持有可变状态**
 *
 * 事务步骤之间确实要传递东西（`seq`、本次写入的事件 id）。但把它存成字段，
 * 就等于让同一个 sink 实例在两次并发写入之间互相踩：
 * A 命令刚写下的 `seq` 被 B 命令覆盖，两条事件拿到同一个 `seq`，
 * 而 `seq` 有 UNIQUE 约束——报错还算好的，更坏的是 A 拿到 B 的幂等键。
 * 所以步骤之间传的是局部变量（见 [Ctx]），对象本身保持无状态。
 *
 * ### 完成才施加数值
 *
 * [CompleteBubble] 是**唯一**写正向事件的地方（撤销追加反向事件）。
 * 「填了数值」和「数值生效」是两回事：先把「体质 +30」记下来、
 * 月底发现一次都没真做，那条记录就成了一句空话。
 */
class BehaviorSinkImpl(
    private val db: SupportSQLiteDatabase,
    private val markdownIo: MarkdownIo,
) : BehaviorSink {

    private val tx = SettlementTransaction(db)

    /** 一次事务内传递的中间结果。不跨事务、不跨线程。 */
    private class Ctx {
        var seq: Long = 0L
        var deduped: Boolean = false
    }

    override suspend fun record(command: Command) {
        val ctx = Ctx()
        tx.execute(command) { step -> runStep(command, ctx, step) }
    }

    override suspend fun recordBatch(commands: List<Command>) {
        if (commands.isEmpty()) return
        val batch = commands.toList()
        val contexts = batch.map { Ctx() }
        tx.executeBatch(batch) { index, command, step ->
            runStep(command, contexts[index], step)
        }
    }

    private fun runStep(command: Command, ctx: Ctx, step: TxStep) {
        when (step) {
            TxStep.TAKE_SEQ -> takeSeq(command, ctx)
            TxStep.WRITE_EVENT -> writeEvent(command, ctx)
            TxStep.REFRESH_DIMENSION_TOTALS -> Unit
            TxStep.RESCHEDULE -> Unit
        }
    }

    // ── 步骤 1 ──────────────────────────────────────────────────────────

    /**
     * 只有要写事件的命令才分配 `seq`。
     *
     * 给不写事件的命令分配会在序列里**留下空洞**，
     * 而"按 seq 切分点续算"依赖它是连续的。
     *
     * ### 幂等键必须在取 `seq` **之前**查
     *
     * 先取 `seq` 再查幂等键，被拦下的那次点击已经把 `MAX(seq)+1` 花掉了：
     * 事务提交时没有任何一行用到它，于是序列里留下一个永远不会被填的空洞。
     * 连点 30 次就是 29 个空洞。查在前，命中即 `return`，`seq` 根本没被取。
     */
    private fun takeSeq(command: Command, ctx: Ctx) {
        if (command is CompleteBubble) {
            val key = completionKey(command)
            if (db.eventIdByKey(key) != null) {
                ctx.deduped = true
                return
            }
        }
        if (command is CompleteBubble || command is UndoCompletion ||
            command is AdjustDimension
        ) {
            ctx.seq = db.longOf("SELECT COALESCE(MAX(seq), 0) + 1 FROM behavior_events")
        }
    }

    /** 完成的幂等键。日期由事件时刻 + 时区派生，`clientOpId` 由调用方给常量。 */
    private fun completionKey(command: CompleteBubble): String = IdempotencyKey.of(
        subjectId = command.itemId,
        localDate = LocalDateResolver.localDate(command.occurredAtUtc, command.tzName).toString(),
        clientOpId = command.clientOpId,
    )

    // ── 步骤 2 ──────────────────────────────────────────────────────────

    private fun writeEvent(command: Command, ctx: Ctx) {
        when (command) {
            is CompleteBubble -> writeCompletion(command, ctx)
            is AdjustDimension -> writeAdjustment(command, ctx)
            is UndoCompletion -> writeUndo(command, ctx)
            is UpsertItem -> markdownIo.upsertItem(command)
            is SkipBubble -> writeSkip(command)
            is SetCompletionState -> {
                val occurrenceId = command.occurrenceId
                val status = if (command.complete) ItemStatus.DONE else ItemStatus.PENDING
                val occurrenceStatus = if (command.complete) OccurrenceStatus.DONE else OccurrenceStatus.PENDING
                if (occurrenceId != null) {
                    OccurrencesRepository(db).setStatus(occurrenceId, occurrenceStatus, command.atUtcMs)
                } else {
                    ItemsRepository(db).setStatus(command.itemId, status, command.atUtcMs)
                }
            }
            is DismissOccurrence -> db.execSQL(
                "UPDATE occurrences SET status = 'dismissed', last_action_at = ? WHERE id = ?",
                arrayOf<Any?>(System.currentTimeMillis(), command.occurrenceId),
            )
            is SnoozeOccurrence -> db.execSQL(
                "UPDATE occurrences SET snooze_until_utc = ? WHERE id = ?",
                arrayOf<Any?>(command.snoozeUntilUtc, command.occurrenceId),
            )
            is RescheduleOccurrence -> writeReschedule(command)
            is DeleteItem -> writeDelete(command)
            is RestoreItem -> writeRestore(command)
            is PurgeTrash -> writePurge(command)
            is PurgeTrashRoots -> purgeRoots(command.itemIds)
            is ImportMarkdown -> error("Import requires an immutable ImportPlan; use MarkdownIo.importFrom")
            is ClearAll -> ClearData.clearAll(db)
            is ResetToDefaults -> ClearData.resetToDefaults(db, markdownIo)
            else -> Unit
        }
    }

    /**
     * 完成一个气泡：写一条事件，施加该气泡上填的维度数值。
     *
     * 幂等：键已存在时**不重复施加**（`ctx.deduped = true`）——
     * 这是"连点 30 次落 1 条"的执行保证。
     */
    private fun writeCompletion(command: CompleteBubble, ctx: Ctx) {
        // TAKE_SEQ 阶段已经查过一次；这里再查是第二道保险（两阶段之间没有写入，
        // 但把"幂等"钉在写事件这一步本身，才不依赖步骤顺序没被人改过）。
        if (ctx.deduped) return
        val localDate = LocalDateResolver.localDate(command.occurredAtUtc, command.tzName).toString()
        val key = completionKey(command)
        findEventByKey(key)?.let {
            ctx.deduped = true
            return
        }

        val now = System.currentTimeMillis()
        val event = BehaviorEvent(
            id = java.util.UUID.randomUUID().toString(),
            seq = ctx.seq,
            occurredAt = command.occurredAtUtc,
            recordedAt = now,
            tzName = command.tzName,
            localDate = localDate,
            source = command.source,
            subjectKind = SubjectKind.ITEM,
            subjectId = command.itemId,
            deltas = DimensionValue.normalizeDeltas(command.dimensionValues),
            idempotencyKey = key,
        )
        appendEvent(event)

        // ⚠ 有实例时**只改实例**，不改条目。
        //
        // 习惯的条目行是"这条习惯是什么"，不是"今天做没做"——它的状态由实例承载。
        // 一并把 `items.status` 改成 done 的后果，是**同一习惯的其他未完成实例**
        // 在时间线上全部显示成已完成（它们读的是同一个条目行），
        // 而用户只做了今天这一个。
        //
        // 一次性气泡（`occurrenceId == null`）没有实例，状态只能落在条目上。
        val occId = command.occurrenceId
        if (occId != null) {
            OccurrencesRepository(db).setStatus(occId, OccurrenceStatus.DONE, now)
        } else {
            ItemsRepository(db).setStatus(command.itemId, ItemStatus.DONE, now)
        }
    }

    /**
     * 手动调整维度总值：写一条 `subject_kind = dimension` 的事件。
     *
     * 仍然走 [appendEvent] 的事件 + 派生值同步，不直接改 `dimension_state`。
     * 这样一次手改可以被重放、可以在导出/修复时与其它事件一起折叠。
     */
    private fun writeAdjustment(command: AdjustDimension, ctx: Ctx) {
        val localDate = LocalDateResolver.localDate(
            command.occurredAtUtc,
            command.tzName,
        ).toString()
        val subjectId = "dimension:${command.dimensionKey}"
        val event = BehaviorEvent(
            id = java.util.UUID.randomUUID().toString(),
            seq = ctx.seq,
            occurredAt = command.occurredAtUtc,
            recordedAt = System.currentTimeMillis(),
            tzName = command.tzName,
            localDate = localDate,
            source = EventSource.USER,
            subjectKind = SubjectKind.DIMENSION,
            subjectId = subjectId,
            deltas = mapOf(command.dimensionKey to Constants.quantize(command.delta)),
            idempotencyKey = IdempotencyKey.of(
                subjectId = subjectId,
                localDate = localDate,
                clientOpId = command.clientOpId,
            ),
        )
        appendEvent(event)
    }

    /**
     * 撤销：追加一条 `deltas` 取负的事件。
     *
     * **不是 UPDATE 也不是 DELETE**——事件不可变是全系统唯一地基。
     * 有实例时只复位这次实例；一次性气泡才复位条目。数值已经减回去了，
     * 状态却留着"已完成"，那是在骗人。
     */
    private fun writeUndo(command: UndoCompletion, ctx: Ctx) {
        val target = markdownIo.eventById(command.targetEventId) ?: return
        val key = IdempotencyKey.of(
            subjectId = target.subjectId,
            localDate = command.localDate,
            clientOpId = command.clientOpId,
        )
        val already = findEventByKey(key) != null
        val now = System.currentTimeMillis()
        if (!already) {
            val event = BehaviorEvent(
                id = java.util.UUID.randomUUID().toString(),
                seq = ctx.seq,
                occurredAt = now,
                recordedAt = now,
                tzName = target.tzName,
                localDate = command.localDate,
                source = EventSource.USER,
                subjectKind = target.subjectKind,
                subjectId = target.subjectId,
                deltas = DimensionValue.retractDeltas(target.deltas),
                idempotencyKey = key,
            )
            appendEvent(event)
        }
        // 即使补偿事件已经存在，也仍然复位状态：ABC 这类“撤销过、状态又被置回 done”
        // 的脏数据只有在这里才能解除，同时不会重复扣星（`already` 时不 append）。
        val occId = command.occurrenceId
        if (occId != null) {
            OccurrencesRepository(db).setStatus(occId, OccurrenceStatus.PENDING, now)
        } else {
            ItemsRepository(db).setStatus(target.subjectId, ItemStatus.PENDING, now)
        }
    }

    /**
     * 跳过：**不施加任何数值**，也不会在第二天变成"错过"。
     *
     * 与 [writeCompletion] 同一条裁决：有实例只改实例。条目行的状态是共享的，
     * 改它等于把同一习惯在别的日子上的实例一起标成跳过。
     */
    private fun writeSkip(command: SkipBubble) {
        val now = System.currentTimeMillis()
        val occId = command.occurrenceId
        if (occId != null) {
            OccurrencesRepository(db).setStatus(occId, OccurrenceStatus.DISMISSED, now)
        } else {
            ItemsRepository(db).setStatus(command.itemId, ItemStatus.SKIPPED, now)
        }
    }

    /**
     * 拖动改时刻：只改这一次，同时更新 UTC 与本地投影，两者必须一起改。
     *
     * ### 时区取**排期的** `anchor_tz`，不是设备时区
     *
     * 一条习惯的"每天 09:00"是相对它建立时的时区说的（`schedules.anchor_tz`）。
     * 用设备时区重算，会让跨时区旅行的人把这条实例挪到错误的绝对时刻上——
     * 而它之后的闹钟按 `due_at_utc` 注册，于是"我明明改回 9 点，它却 1 点响"。
     * 排期读不到时（脏数据）才退回设备时区。
     */
    private fun writeReschedule(command: RescheduleOccurrence) {
        val minute = command.newLocalMinute
        require(minute in 0..1439) { "minute 越界: $minute" }
        val occ = markdownIo.occurrenceById(command.occurrenceId) ?: return
        if (minute == occ.localMinute) return
        val zoneName = cumulo.data.repo.SchedulesRepository(db)
            .byId(occ.scheduleId)?.anchorTz
            ?: markdownIo.timezone()
        val date = occ.localDate.ifBlank {
            LocalDateResolver.localDate(occ.dueAtUtc, zoneName).toString()
        }
        val localTime = java.time.LocalDate.parse(date).atTime(minute / 60, minute % 60)
        val wall = resolveWall(localTime, java.time.ZoneId.of(zoneName))
        require(wall is WallTime.Ok) { "目标时刻在排期时区不存在: $localTime / $zoneName" }
        db.execSQL(
            // An explicit move replaces a prior snooze; keep both changes atomic.
            "UPDATE occurrences SET due_at_utc = ?, local_date = ?, local_minute = ?, snooze_until_utc = NULL WHERE id = ?",
            arrayOf<Any?>(
                wall.zdt.toInstant().toEpochMilli(), date, minute, command.occurrenceId,
            ),
        )
    }

    /**
     * 标记子树并取消排期，保留事件和实例供回收站恢复。
     * 提醒租约留给后续对账取消系统 PendingIntent，永久清除时再删除元数据。
     */
    private fun writeDelete(command: DeleteItem) {
        val ids = subtreeIds(command.itemId)
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val placeholders = ids.joinToString(",") { "?" }
        db.execSQL(
            "UPDATE items SET deleted_at = ?, updated_at = ?" +
                " WHERE id IN ($placeholders) AND deleted_at IS NULL",
            arrayOf<Any?>(now, now, *ids.toTypedArray()),
        )
        val scheduleIds = scheduleIdsOf(ids)
        if (scheduleIds.isNotEmpty()) {
            val schedPlaceholders = scheduleIds.joinToString(",") { "?" }
            db.execSQL(
                "UPDATE schedules SET status = 'cancelled', version = version + 1" +
                    " WHERE id IN ($schedPlaceholders)",
                scheduleIds.toTypedArray(),
            )
        }
    }

    /** 从回收站恢复：清删除标记，排期改回 active。实例由调用方随后对账补回。 */
    private fun writeRestore(command: RestoreItem) {
        val ids = subtreeIds(command.itemId)
        if (ids.isEmpty()) return
        val placeholders = ids.joinToString(",") { "?" }
        db.execSQL(
            "UPDATE items SET deleted_at = NULL WHERE id IN ($placeholders)",
            ids.toTypedArray(),
        )
        val scheduleIds = scheduleIdsOf(ids)
        if (scheduleIds.isNotEmpty()) {
            val schedPlaceholders = scheduleIds.joinToString(",") { "?" }
            db.execSQL(
                "UPDATE schedules SET status = 'active', version = version + 1" +
                    " WHERE id IN ($schedPlaceholders)",
                scheduleIds.toTypedArray(),
            )
        }
    }

    /**
     * 回收站清理：把早于保留期的删除根**物理**删掉。
     *
     * 这才是"用户点删除"之外真正丢弃数据的路径：退数值、删事件、删闹钟 / 实例 / 排期 / 子树。
     * 保留为独立路径而不是删完再跑定时任务：清理与"用户点删除"的意图不同——
     * 前者是"这条记录永远不要了"，后者是"先放这儿看看"。
     *
     * 根的判定与回收站列表完全一致（[ItemsRepository.trashRoots]）：自身已删除，
     * 且父为空或父未删除。父仍存活的已删子任务同样是可见的回收站根；
     * 父已删除时子任务随父整棵子树清理，不会单独列出。
     */
    private fun writePurge(command: PurgeTrash) {
        val cutoff = command.nowUtcMs - Constants.TRASH_RETENTION_MS
        val roots = ItemsRepository(db).trashRoots()
            .filter { (it.deletedAt ?: 0L) < cutoff }
            .map { it.id }
        purgeRoots(roots)
    }

    /** 真正删除给定的回收站根。只接受仍在回收站里的根，避免误删活条目。 */
    private fun purgeRoots(candidates: List<String>) {
        if (candidates.isEmpty()) return
        val roots = ItemsRepository(db).trashRoots().mapTo(HashSet()) { it.id }
        val selected = candidates.filter { it in roots }.distinct()
        val affectedDimensions = HashSet<String>()
        for (root in selected) {
            val ids = subtreeIds(root)
            if (ids.isEmpty()) continue
            val scheduleIds = scheduleIdsOf(ids)
            for (id in ids) {
                affectedDimensions += dimensionsOfEvents(id)
                db.delete("behavior_events", "subject_id = ?", arrayOf(id))
                db.delete(
                    "android_alarms",
                    "schedule_id IS NULL AND occurrence_id = ?",
                    arrayOf(ItemAlarmIds.of(id)),
                )
            }
            if (scheduleIds.isNotEmpty()) {
                deleteAlarmsOfSchedules(scheduleIds)
                val schedPlaceholders = scheduleIds.joinToString(",") { "?" }
                db.execSQL(
                    "DELETE FROM occurrences WHERE schedule_id IN ($schedPlaceholders)",
                    scheduleIds.toTypedArray(),
                )
                db.execSQL(
                    "DELETE FROM schedules WHERE id IN ($schedPlaceholders)",
                    scheduleIds.toTypedArray(),
                )
            }
            // items 的自引用外键会带掉子树与 item_dimensions。
            db.delete("items", "id = ?", arrayOf(root))
        }
        rebuildDimensionState(affectedDimensions)
    }

    /**
     * 根 + 全部后代 id（不论删除态）。
     *
     * `visited` 不是保险而是必需：脏数据里可能出现 A→B→A 的父子环
     * （手改库、或两次导入互相回填 parent_id）。没有它这段 BFS 永不终止，
     * 表现为"点删除，界面卡死"。
     */
    private fun subtreeIds(rootId: String): List<String> {
        val out = ArrayList<String>()
        val queue = ArrayDeque<String>().apply { add(rootId) }
        val visited = HashSet<String>()
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!visited.add(id)) continue
            out += id
            db.query("SELECT id FROM items WHERE parent_id = ?", arrayOf(id)).use { c ->
                while (c.moveToNext()) queue += c.getString(0)
            }
        }
        return out
    }

    private fun scheduleIdsOf(itemIds: List<String>): List<String> {
        if (itemIds.isEmpty()) return emptyList()
        val placeholders = itemIds.joinToString(",") { "?" }
        return db.query(
            "SELECT id FROM schedules WHERE item_id IN ($placeholders)",
            itemIds.toTypedArray(),
        ).use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) out += c.getString(0)
            out
        }
    }

    private fun deleteAlarmsOfSchedules(scheduleIds: List<String>) {
        val placeholders = scheduleIds.joinToString(",") { "?" }
        db.execSQL(
            "DELETE FROM android_alarms WHERE occurrence_id IN" +
                " (SELECT id FROM occurrences WHERE schedule_id IN ($placeholders))",
            scheduleIds.toTypedArray(),
        )
    }

    private fun dimensionsOfEvents(itemId: String): Set<String> {
        val dimensions = HashSet<String>()
        db.query(
            "SELECT deltas FROM behavior_events WHERE subject_id = ?",
            arrayOf(itemId),
        ).use { c ->
            while (c.moveToNext()) {
                dimensions += Deltas.decode(c.getString(0)).keys
            }
        }
        return dimensions
    }

    private fun rebuildDimensionState(keys: Set<String>) {
        val totals = keys.associateWith { 0.0 }.toMutableMap()
        db.query("SELECT deltas FROM behavior_events ORDER BY seq").use { c ->
            while (c.moveToNext()) {
                for ((key, delta) in Deltas.decode(c.getString(0))) {
                    if (key in totals) totals[key] = Constants.quantize((totals[key] ?: 0.0) + delta)
                }
            }
        }
        for (key in keys) {
            val dimensionExists = db.query(
                "SELECT 1 FROM dimensions WHERE key = ?",
                arrayOf(key),
            ).use { it.moveToFirst() }
            if (!dimensionExists) continue
            db.execSQL(
                "INSERT INTO dimension_state (owner_id, dimension_key, total_value) VALUES ('local', ?, ?)" +
                    " ON CONFLICT(owner_id, dimension_key) DO UPDATE SET total_value = excluded.total_value",
                arrayOf<Any?>(key, totals[key] ?: 0.0),
            )
        }
    }

    /**
     * 追加事件并**同步累计值**。
     *
     * 累计值与事件同一事务写入，而不是事后"刷新"：
     * 分两步做的话，两步之间的窗口里读到的 `dimension_state`
     * 与 `behavior_events` 不一致——而计划页的等级正是从它算出来的。
     */
    private fun appendEvent(event: BehaviorEvent) {
        db.execSQL(
            """
            INSERT INTO behavior_events (id, owner_id, seq, occurred_at, recorded_at, tz_name,
                                         local_date, source, subject_kind, subject_id,
                                         deltas, idempotency_key)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """.trimIndent(),
            arrayOf<Any?>(
                event.id, event.ownerId, event.seq, event.occurredAt, event.recordedAt,
                event.tzName, event.localDate, event.source.name.lowercase(),
                event.subjectKind.name.lowercase(), event.subjectId,
                Deltas.encode(event.deltas), event.idempotencyKey,
            ),
        )
        for ((key, delta) in event.deltas) {
            db.execSQL(
                "INSERT OR IGNORE INTO dimension_state (owner_id, dimension_key, total_value)" +
                    " VALUES ('local', ?, 0)",
                arrayOf<Any?>(key),
            )
            db.execSQL(
                "UPDATE dimension_state SET total_value = ? WHERE owner_id = 'local' AND dimension_key = ?",
                arrayOf<Any?>(Constants.quantize(totalOf(key) + delta), key),
            )
        }
    }

    /** 幂等键 → 事件 id。只读 id 就够，"命中了吗"不需要反序列化整条事件。 */
    private fun SupportSQLiteDatabase.eventIdByKey(key: String): String? =
        query("SELECT id FROM behavior_events WHERE idempotency_key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun findEventByKey(key: String): BehaviorEvent? =
        db.query("SELECT id FROM behavior_events WHERE idempotency_key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { markdownIo.eventById(it) } else null
        }

    private fun totalOf(key: String): Double =
        db.query(
            "SELECT total_value FROM dimension_state WHERE owner_id = 'local' AND dimension_key = ?",
            arrayOf(key),
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }
}

/** 便捷读：单值查询。 */
internal fun SupportSQLiteDatabase.longOf(sql: String): Long =
    query(sql).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
