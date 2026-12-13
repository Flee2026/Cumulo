package cumulo.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import cumulo.core.command.UpsertItem
import cumulo.core.md.JsonTransfer
import cumulo.core.md.MdExporter
import cumulo.core.md.MdImporter
import cumulo.core.md.MdSnapshot
import cumulo.core.model.BehaviorEvent
import cumulo.core.model.EventSource
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.Occurrence
import cumulo.core.model.Schedule
import cumulo.core.model.SubjectKind
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.RepeatSpec
import cumulo.core.scheduling.WallTime
import cumulo.core.scheduling.resolveWall
import cumulo.core.time.LocalDateResolver
import cumulo.data.repo.ItemsRepository
import cumulo.data.repo.OccurrencesRepository
import cumulo.data.repo.SchedulesRepository
import cumulo.data.repo.SettingsRepository
import cumulo.data.repo.stringOrNull

/**
 * Markdown 格式的导入 / 导出落库层。
 *
 * 分工：
 *  - `cumulo.core.md.*` —— **纯函数**，把数据变成 md 文本 / 把 md 文本变成数据
 *  - 这里 —— **IO**，读库与写库
 *
 * 这么分的理由：导出内容必须能在无 Android 的环境里逐字节断言。
 * 若读写都写在这里，`MdRoundTripTest` 就得上真机。
 */
class MarkdownIo(
    private val db: SupportSQLiteDatabase,
    private val assets: AssetDefaults,
) {

    private val items = ItemsRepository(db)
    private val occurrences = OccurrencesRepository(db)
    private val schedules = SchedulesRepository(db)
    private val settings = SettingsRepository(db)

    // ── 导出 ────────────────────────────────────────────────────────────

    /** 读全库 → 快照。 */
    fun snapshot(): MdSnapshot {
        val all = items.all()
        val values = items.dimensionValuesOf(all.map { it.id })
        val habitIds = all.filter { it.kind == ItemKind.TASK && it.taskSubtype == TaskSubtype.HABIT }
        val repeats = LinkedHashMap<String, RepeatSpec>()
        for (h in habitIds) {
            // 没有排期的习惯导出成"不重复"（三列全 0），而不是漏掉这一行——
            // 漏掉会让导出文件少一条，而用户看不出少了什么。
            repeats[h.id] = schedules.byItem(h.id)?.repeat ?: RepeatSpec.NONE
        }
        return MdSnapshot(
            dimensions = DimensionSnapshot.of(db),
            habits = habitIds,
            tasks = all.filter { it.kind == ItemKind.TASK && it.taskSubtype == TaskSubtype.TODO },
            plans = all.filter { it.kind == ItemKind.PLAN },
            dimensionValues = values,
            schedules = repeats,
            settings = settings.exportable(),
        )
    }

    /** v3 单文档 Markdown。 */
    fun exportMarkdown(exportedLocal: String): String =
        MdExporter.document(snapshot(), exportedLocal)

    /** v3 紧凑 JSON。 */
    fun exportJson(exportedLocal: String): String =
        JsonTransfer.export(snapshot(), exportedLocal)

    /**
     * 干跑报告：**不写库**，只数会变成什么样。
     *
     * 必须在真正导入前给用户看。导入是**覆盖式**的，而"我以为只导入了 3 条"
     * 和"库里的同名条目全被这份文件覆盖了"之间的差别，
     * 只有在导入前那一刻还能挽回。
     *
     * 新建与更新各占多少由 [MdImporter.planImport] 判定——
     * 它与 [applyImport] 共用同名条目逐行匹配规则。
     */
    fun dryRunParsed(parsed: MdImporter.Parsed): DryRun {
        val existingKeys = DimensionSnapshot.keysOf(db)
        val (_, dimNotes) = MdImporter.toDimensions(parsed.dimensions, existingKeys)
        val plan = MdImporter.planImport(
            parsed = parsed,
            existingDimensionKeys = existingKeys,
            existingTaskTitles = items.importRows("task", "todo").map { it.first },
            existingHabitTitles = items.importRows("task", "habit").map { it.first },
            existingPlanTitles = items.importRows("plan", null).map { it.first },
        )
        return DryRun(
            newDimensions = plan.newDimensions.size,
            updatedDimensions = plan.updatedDimensions.size,
            newHabits = plan.newHabits.size,
            updatedHabits = plan.updatedHabits.size,
            newTasks = plan.newTasks.size,
            updatedTasks = plan.updatedTasks.size,
            newPlans = plan.newPlans.size,
            updatedPlans = plan.updatedPlans.size,
            problems = parsed.problems + dimNotes,
        )
    }

    class DryRun(
        val newDimensions: Int,
        val updatedDimensions: Int,
        val newHabits: Int,
        val updatedHabits: Int,
        val newTasks: Int,
        val updatedTasks: Int,
        val newPlans: Int,
        val updatedPlans: Int,
        problems: List<String>,
    ) {
        val problems: List<String> = java.util.Collections.unmodifiableList(problems.toList())
        val total: Int get() = newHabits + updatedHabits + newTasks + updatedTasks + newPlans + updatedPlans
        val newItems: Int get() = newHabits + newTasks + newPlans
        val updatedItems: Int get() = updatedHabits + updatedTasks + updatedPlans
    }

    // ── 导入 ────────────────────────────────────────────────────────────

    /**
     * 写库。调用方必须先通过 [prepareSource] 完成解析，并在事务内调用本方法。
     *
     * ⚠ 解析在事务外已完成（`ImportMarkdown` 的契约）：
     * 任何解析失败都发生在一行都没写之前。
     *
     * ### 导入是**覆盖式**的：重复导入同一份文件不会产生重复条目
     *
     * 真机实测过的 bug：每一条都用 `UUID.randomUUID()` 新建，于是
     * "导一次、导一次"就多一份。症状是习惯页多出四条同名习惯、
     * 待办页多出几条同名任务，而用户看不出任何异常——
     * 每一行单独看都合理，只有**总数**不对。
     *
     * 交换格式没有 id；同类同名行按文件出现次序与已有行的导出次序逐一配对，
     * 命中时更新，已有行数量不足时新增。
     *
     * 为什么是覆盖而不是"跳过已存在的"：用户改完 md 再导回来，
     * 期望的是**文件里的内容生效**。跳过会让"我明明改了却没反应"。
     *
     * 任务的导出次序是 sort_order、created_at，习惯与计划表是 created_at；
     * 完全相同的排序键保留 SQLite 的 rowid 次序。文件没有稳定身份，
     * 若同名行在导出后重排或来自另一数据库，就无法唯一恢复原来的对应关系。
     * 文件只保存父标题，重名父级无法唯一还原，解析结果会提示这一限制。
     */
    private fun applyImport(db: SupportSQLiteDatabase, plan: ImportPlan) {
        val parsed = plan.parsed

        val existingKeys = DimensionSnapshot.keysOf(db)
        val (dims, _) = MdImporter.toDimensions(parsed.dimensions, existingKeys)
        for (d in dims) {
            // 同 key → **覆盖**名称 / 顺序，key 本身不动
            // （它是 `item_dimensions` 的关联键，改了就等于切断历史数据）。
            db.execSQL(
                "INSERT INTO dimensions (key, name, sort_order) VALUES (?,?,?)" +
                    " ON CONFLICT(key) DO UPDATE SET" +
                    " name = excluded.name, sort_order = excluded.sort_order",
                arrayOf<Any?>(d.key, d.name, d.sortOrder),
            )
        }
        // 只导入白名单中经过类型和范围校验的用户偏好。
        //
        // 两个理由都不允许"照单全收"：
        // ① 时区是**设备派生值**——把它从导出文件导回来，会把别人（或旅途中）的时区
        //    覆盖到这台设备上，之后所有归属日与闹钟锚点都跟着错；
        // ② 文件里可能含本版本不认识的键（手改、旧版本、别的分支）。认不得就写进去，
        //    等于往 `app_meta` 里放一批**没有任何读取方**的行，而"设置了却不生效"
        //    比"拒绝这个键"更难排查。
        for ((k, v) in parsed.settings) {
            when (k) {
                SettingsRepository.Keys.NOTIFICATIONS_ENABLED,
                SettingsRepository.Keys.MUTED -> if (v in setOf("0", "1", "true", "false")) settings.put(k, v)
                SettingsRepository.Keys.REMINDER_REPEAT_COUNT -> v.toIntOrNull()?.takeIf { it in 1..99 }
                    ?.let(settings::setRepeatCount)
                SettingsRepository.Keys.REMINDER_REPEAT_INTERVAL_MINUTES -> v.toIntOrNull()?.takeIf { it in 1..1440 }
                    ?.let(settings::setRepeatIntervalMinutes)
            }
        }

        val repo = ItemsRepository(db)

        // 任务先落（不带父级），再回填 parent_id——
        // 反过来的话，子任务可能先于父任务被插入，而它指向一个还不存在的行。
        val taskMatches = MdImporter.matchTitles(parsed.tasks.map { it.title }, repo.importRows("task", "todo"))
        val taskIds = taskMatches.map { it ?: java.util.UUID.randomUUID().toString() }
        for ((index, t) in parsed.tasks.withIndex()) {
            val id = taskIds[index]
            upsertTask(
                db, id, t.title, t.dueDate, t.dueMinute, t.dueSecond, t.status, t.values,
                subtype = "todo", sortOrder = t.sortOrder,
            )
        }
        val parentIds = MdImporter.taskParents(parsed.tasks, taskIds)
        for (index in taskIds.indices) {
            db.execSQL("UPDATE items SET parent_id = ? WHERE id = ?", arrayOf<Any?>(parentIds[index], taskIds[index]))
        }
        val habitMatches = MdImporter.matchTitles(parsed.habits.map { it.title }, repo.importRows("task", "habit"))
        for ((index, h) in parsed.habits.withIndex()) {
            val existing = habitMatches[index]
            val id = existing ?: java.util.UUID.randomUUID().toString()
            upsertTask(
                db, id, h.title, null, h.dueMinute, h.dueSecond, h.status, h.values,
                subtype = "habit",
            )
            // 习惯必须带排期，否则它不会在任何一天出现——那不是习惯，是一条永远待办的任务。
            //
            // ⚠ `anchor_tz` 必须**传参**，不能写成字面 NULL：
            // 它在 schema 里是 `NOT NULL`（时区是归属日的计算依据，不能猜）。
            // 真机实测：这里原本是 `VALUES (?,?,?,?,NULL,…)`，导入习惯直接抛
            // `NOT NULL constraint failed: schedules.anchor_tz`。
            //
            // 三列全 0（不重复）的习惯**不写排期**：`validateSchedule` 明令禁止，
            // 而写一条空排期只会让它既不重复、又永远不产生实例——
            // 一条既不重复也不发生的习惯等于一条隐形数据。
            val repeat = h.repeat
            // 复用**已有**排期，而不是每次都按 item.id 造一条新的。
            //
            // 排期按 `item_id` 关联（`SchedulesRepository.byItem`），而 id 是另一回事。
            // 覆盖导入时若用 `id = item.id` 新建，原有的那条（id 不同）留在库里，
            // 于是同一个习惯有两条排期 → 同一个实例被生成两次（`UNIQUE(schedule_id, ordinal)`
            // 拦不住，因为 schedule_id 不同），时间线上出现双份。
            // 而删除分支用 `schedules.delete(id)` 删的是**新 id**，删不到原来那条。
            val existingSchedule = schedules.byItem(id)
            if (!repeat.isNone) {
                // 起点与锚点时区：库里已有就沿用，避免"导一次文件，习惯的时区被换成
                // 导入者所在时区"。没有才用今天 + 设备时区。
                //
                // **时刻跟着文件走，日期跟着库走**：
                // md 里的 `due_minute` 是这条习惯的时刻（它是用户会在文件里改的唯一
                // 时间字段）。库里的 `start_local` 同时承载"从哪天开始"，重排日期会
                // 让已生成的实例序号与规则对不上；而只沿用整个 `startLocal` 又会让
                // 文件里改过的时刻被静默忽略——报告写"已覆盖"，界面还是旧时刻。
                val start = if (existingSchedule == null) {
                    LocalDateResolver.dateTimeLabel(
                        java.time.LocalDate.now(),
                        h.dueMinute ?: 0,
                        h.dueSecond ?: 0,
                    )
                } else {
                    val minute = h.dueMinute
                    if (minute == null) {
                        existingSchedule.startLocal
                    } else {
                        LocalDateResolver.dateTimeLabel(
                            java.time.LocalDate.parse(existingSchedule.startLocal.substringBefore('T')),
                            minute,
                            h.dueSecond ?: 0,
                        )
                    }
                }
                val schedule = Schedule(
                    id = existingSchedule?.id ?: id,
                    itemId = id,
                    startLocal = start,
                    anchorTz = existingSchedule?.anchorTz ?: java.time.ZoneId.systemDefault().id,
                    repeat = repeat,
                )
                schedules.upsert(schedule)
                h.dueMinute?.let { minute ->
                    rescheduleImportedPendingOccurrences(schedule, minute, h.dueSecond ?: 0)
                }
            } else {
                // 三列全 0 = 不重复 ⇒ 正是现在建的排期不再存在，按 item 删。
                schedules.deleteByItem(id)
            }
        }
        val planMatches = MdImporter.matchTitles(parsed.plans.map { it.title }, repo.importRows("plan", null))
        for ((index, p) in parsed.plans.withIndex()) {
            val existing = planMatches[index]
            val id = existing ?: java.util.UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            // `note` 承载计划表格的编码（见 `PlanTable` 的 `encode`）。
            // 缺列（旧文件）时是 null，与"没有表格"同义。
            if (existing == null) {
                db.execSQL(
                    "INSERT INTO items (id, owner_id, kind, task_subtype, title, note, status," +
                        " parent_id, due_date, due_minute, due_second, created_at, updated_at, version)" +
                        " VALUES (?, 'local', 'plan', NULL, ?, ?, ?, NULL, NULL, NULL, NULL, ?, ?, 1)",
                    arrayOf<Any?>(id, p.title, p.tableJson, p.status.name.lowercase(), now, now),
                )
            } else {
                db.execSQL(
                    "UPDATE items SET note = ?, status = ?, updated_at = ?, version = version + 1" +
                        " WHERE id = ?",
                    arrayOf<Any?>(p.tableJson, p.status.name.lowercase(), now, id),
                )
            }
            db.execSQL("DELETE FROM item_dimensions WHERE item_id = ?", arrayOf<Any?>(id))
            putValues(db, id, p.values)
        }
    }

    /** An imported time updates pending instances in the same transaction as their rule. */
    private fun rescheduleImportedPendingOccurrences(schedule: Schedule, minute: Int, second: Int) {
        val zone = java.time.ZoneId.of(schedule.anchorTz)
        for (occurrence in occurrences.pendingOf(schedule.id)) {
            val date = occurrence.localDate.takeIf { it.isNotBlank() }
                ?.let(java.time.LocalDate::parse)
                ?: LocalDateResolver.localDate(occurrence.dueAtUtc, schedule.anchorTz)
            val localTime = date.atTime(minute / 60, minute % 60, second)
            val wall = resolveWall(localTime, zone)
            require(wall is WallTime.Ok) { "导入时刻在排期时区不存在: $localTime / ${schedule.anchorTz}" }
            occurrences.setDue(
                id = occurrence.id,
                dueAtUtc = wall.zdt.toInstant().toEpochMilli(),
                localDate = date.toString(),
                localMinute = minute,
            )
        }
    }

    /**
     * Parses outside the transaction and returns the exact payload to be confirmed.
     */
    fun prepareParsed(parsed: MdImporter.Parsed): ImportPlan = prepareParsed(parsed, null)

    private fun prepareParsed(parsed: MdImporter.Parsed, sourceDigest: String?): ImportPlan {
        val frozen = parsed.freeze()
        val run = dryRunParsed(frozen)
        val digest = sourceDigest ?: sha256(frozen.toString().toByteArray(Charsets.UTF_8))
        return ImportPlan(frozen, run, digest)
    }

    /** 自动识别 JSON（首个非空白字符 `{`）或 Markdown。 */
    fun prepareSource(text: String): ImportPlan {
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_IMPORT_BYTES) { "Import exceeds 32 MiB" }
        return prepareSource(text, sha256(bytes))
    }

    internal fun prepareSource(text: String, sourceDigest: String): ImportPlan {
        val parsed = if (looksLikeJson(text)) {
            JsonTransfer.parse(text)
        } else {
            val version = markdownVersion(text)
            if (version != null && version !in 2..3) {
                throw cumulo.core.md.MdFormatException(
                    "不支持的 Markdown 版本 $version（本版本只接受 2/3）",
                )
            }
            MdImporter.parse(splitSections(text))
        }
        return prepareParsed(parsed, sourceDigest)
    }

    /** Writes the exact immutable preview plan in one transaction after creating a backup. */
    fun importFrom(context: Context, plan: ImportPlan): ImportResult<ImportReceipt> {
        val run = plan.summary
        val backup = try {
            exportTo(CumuloDatabase.backupRoot(context), "pre-import-${System.currentTimeMillis()}")
        } catch (e: Exception) {
            return ImportResult.Failure(ImportStage.BACKUP, e.message)
        }
        val command = cumulo.core.command.ImportMarkdown(
            fileCount = 1,
            itemCount = run.total,
            eventCount = 0,
            dimensionCount = run.newDimensions + run.updatedDimensions,
        )
        val committed = try {
            SettlementTransaction(db).execute(command) { step ->
                if (step == cumulo.core.transaction.TxStep.WRITE_EVENT) applyImport(db, plan)
            }
        } catch (e: Exception) {
            return ImportResult.Failure(ImportStage.APPLY, e.message)
        }
        if (!committed) return ImportResult.Failure(ImportStage.APPLY)
        runCatching { rotateAutomaticBackups(CumuloDatabase.backupRoot(context)) }
        return ImportResult.Success(ImportReceipt(run, backup))
    }

    /** 写一份 v3 Markdown 到目录。供「导出」与「导入前备份」共用。 */
    fun exportTo(dir: File, prefix: String): String {
        val target = File(dir, prefix)
        if (!target.exists() && !target.mkdirs()) {
            throw java.io.IOException("无法创建导出目录：$target")
        }
        val file = File(target, "cumulo.md")
        try {
            file.writeText(exportMarkdown(exportTimestamp()), Charsets.UTF_8)
        } catch (e: Exception) {
            if (isAutomaticBackup(prefix)) {
                target.deleteRecursively()
            }
            throw e
        }
        return file.absolutePath
    }

    fun rotateAutomaticBackups(directory: File, now: Long = System.currentTimeMillis()) {
        val cutoff = now - BACKUP_RETENTION_MS
        val backups = directory.listFiles()
            .orEmpty()
            .filter {
                it.isDirectory && isAutomaticBackup(it.name)
            }
            .sortedByDescending { it.lastModified() }
        backups.forEachIndexed { index, backup ->
            if (index >= BACKUP_LIMIT || backup.lastModified() < cutoff) {
                check(backup.deleteRecursively()) { "Unable to remove expired automatic backup: $backup" }
            }
        }
    }

    private fun isAutomaticBackup(name: String): Boolean =
        listOf("pre-import-", "pre-reset-", "pre-clear-").any(name::startsWith)

    /**
     * 写入一条任务/习惯，**存在则更新**。
     *
     * @param id 已匹配的行传它的 id；不存在时传新 id。
     * @param subtype `habit` 还是 `todo`。
     *
     * ⚠ 真机实测踩过两个坑，都在下面这几句里：
     * 1. 类别**硬编码 `'todo'`** → 导入的习惯变成待办，
     *    而原来那条 habit 还在（导入当时是追加语义）。症状是
     *    "导回来一次，习惯页少一条、待办页多一条"。教训：类别是数据的一部分，
     *    不能在写入点用默认值糊过去。
     * 2. 每次都新建 → 重复导入产生重复条目。修法是**按自然键 upsert**，
     *    见 [applyImport] 的类注释。
     */
    private fun upsertTask(
        db: SupportSQLiteDatabase,
        id: String,
        title: String,
        dueDate: String?,
        dueMinute: Int?,
        dueSecond: Int?,
        status: ItemStatus,
        values: Map<String, Double>,
        subtype: String,
        sortOrder: Int? = null,
    ) {
        val now = System.currentTimeMillis()
        // 用 `execSQL` 而不是 `db.update(ContentValues)`：后者在 `SupportSQLiteDatabase`
        // 上有两个重载且参数顺序容易看错，而这里需要"更新了几行"来判断是新增还是更新——
        // 自己数比拿返回值更不容易写错。
        db.execSQL(
            "UPDATE items SET title = ?, task_subtype = ?, status = ?, due_date = ?," +
                " due_minute = ?, due_second = ?, updated_at = ?," +
                " sort_order = COALESCE(?, sort_order) WHERE id = ?",
            arrayOf<Any?>(
                title, subtype, status.name.lowercase(), dueDate, dueMinute, dueSecond, now,
                sortOrder, id,
            ),
        )
        if (!exists(db, "items", id)) {
            db.execSQL(
                "INSERT INTO items (id, owner_id, kind, task_subtype, title, note, status," +
                    " parent_id, due_date, due_minute, due_second, created_at, updated_at, version," +
                    " sort_order) VALUES (?, 'local', 'task', ?, ?, NULL, ?, NULL, ?, ?, ?, ?, ?, 1," +
                    " COALESCE(?, (SELECT COALESCE(MAX(sort_order) + 1, 0) FROM items" +
                    " WHERE kind = 'task' AND task_subtype = 'todo' AND deleted_at IS NULL)))",
                arrayOf<Any?>(
                    id, subtype, title, status.name.lowercase(), dueDate, dueMinute, dueSecond,
                    now, now, sortOrder,
                ),
            )
        }
        // 维度数值是**覆盖**的：文件里没写的维度就是没有，而不是保留库里的旧值。
        db.execSQL("DELETE FROM item_dimensions WHERE item_id = ?", arrayOf<Any?>(id))
        putValues(db, id, values)
    }

    /** 行是否存在。只用于 upsert 分支判断——比 `update()` 的返回值更不容易搞错参数顺序。 */
    private fun exists(db: SupportSQLiteDatabase, table: String, id: String): Boolean =
        db.query(rowExistsSql(table), arrayOf(id)).use { it.moveToNext() }

    /**
     * 覆盖写某条目的维度数值。
     *
     * **未知维度必须报错**：`item_dimensions.dimension_key` 有外键指向 `dimensions(key)`，
     * 未知 key 会以 SQLite 的外键错误抛出来——那条信息（"FOREIGN KEY constraint failed"）
     * 对用户和排查者都指向不了"是你文件里第 3 行的 `体力=3` 写错了"。
     * 所以先在应用层查一次，把 key 名字带进异常，让事务整体回滚并原样报给用户。
     */
    private fun putValues(db: SupportSQLiteDatabase, itemId: String, values: Map<String, Double>) {
        for ((key, raw) in values) {
            if (raw == 0.0) continue
            if (!exists(db, "dimensions", key)) {
                throw IllegalArgumentException("未知维度：$key（文件里的维度数值用了一个库里不存在的维度 key）")
            }
            db.execSQL(
                "INSERT INTO item_dimensions (item_id, dimension_key, value) VALUES (?,?,?)",
                arrayOf<Any?>(itemId, key, raw),
            )
        }
    }

    // ── 单行读（sink 用） ───────────────────────────────────────────────

    fun eventById(id: String): BehaviorEvent? =
        db.query("SELECT * FROM behavior_events WHERE id = ?", arrayOf(id)).use { c ->
            if (!c.moveToNext()) return null
            BehaviorEvent(
                id = c.getString(c.getColumnIndexOrThrow("id")),
                seq = c.getLong(c.getColumnIndexOrThrow("seq")),
                occurredAt = c.getLong(c.getColumnIndexOrThrow("occurred_at")),
                recordedAt = c.getLong(c.getColumnIndexOrThrow("recorded_at")),
                tzName = c.getString(c.getColumnIndexOrThrow("tz_name")),
                localDate = c.getString(c.getColumnIndexOrThrow("local_date")),
                source = runCatching {
                    EventSource.valueOf(c.getString(c.getColumnIndexOrThrow("source")).uppercase())
                }.getOrDefault(EventSource.USER),
                subjectKind = runCatching {
                    SubjectKind.valueOf(c.getString(c.getColumnIndexOrThrow("subject_kind")).uppercase())
                }.getOrDefault(SubjectKind.ITEM),
                subjectId = c.getString(c.getColumnIndexOrThrow("subject_id")),
                deltas = cumulo.core.model.Deltas.decode(c.stringOrNull("deltas")),
                idempotencyKey = c.getString(c.getColumnIndexOrThrow("idempotency_key")),
            )
        }

    fun occurrenceById(id: String): Occurrence? = occurrences.byId(id)

    fun timezone(): String = settings.timezone()

    /** 出厂维度（供「重置软件数据」写回）。 */
    fun factoryDimensions() = assets.dimensions()

    /** 出厂节假日。 */
    fun factoryHolidays() = assets.holidays()

    /** 底层句柄。仅供同包的 [ClearData] 在已持有本对象时复用。 */
    internal fun dbHandle(): SupportSQLiteDatabase = db

    /**
     * 新建/更新一个气泡（供 `UpsertItem` 使用）。
     *
     * 排期的三种意图各走各的分支，**不能合并**：
     * - `deleteSchedule = true` → 删掉该条目的排期与其实例（习惯降级成待办）；
     * - `schedule != null` → 写入/更新排期；
     * - 两者都没有 → 不碰排期（改标题、改时刻不该动重复规则）。
     */
    fun upsertItem(command: UpsertItem) {
        items.upsert(command.item)
        items.putDimensionValues(command.item.id, command.dimensionValues)
        if (command.deleteSchedule) {
            schedules.deleteByItem(command.item.id)
        }
        val schedule = command.schedule ?: return
        // 三列全 0 = 不重复 ⇒ **删掉排期**，而不是写一条永远不产生实例的空排期。
        // `validateSchedule` 已经把"给不重复的条目排期"判为非法，
        // 而这里是从库里读出来的旧数据，绕过那道校验——所以必须在这里再判一次。
        if (schedule.repeat.isNone) {
            schedules.delete(schedule.id)
            return
        }
        SchedulesRepository(db).upsert(
            cumulo.core.model.Schedule(
                id = schedule.id,
                itemId = command.item.id,
                startLocal = schedule.startLocal,
                anchorTz = schedule.anchorTz,
                repeat = schedule.repeat,
                reminderOffsetMin = schedule.reminderOffsetMin,
            ),
        )
    }

    companion object {
        private const val BACKUP_LIMIT = 3
        private const val BACKUP_RETENTION_MS = 7L * 24 * 60 * 60 * 1000

        /**
         * 导入时**允许被文件覆盖**的设置键。
         *
         * 时区不在这里（设备派生值）。新增设置键时必须先想清楚
         * "它是用户的偏好还是这台设备的属性"——属性不进白名单。
         */
        val IMPORTABLE_SETTINGS: Set<String> = setOf(
            SettingsRepository.Keys.NOTIFICATIONS_ENABLED,
            SettingsRepository.Keys.MUTED,
            SettingsRepository.Keys.REMINDER_REPEAT_COUNT,
            SettingsRepository.Keys.REMINDER_REPEAT_INTERVAL_MINUTES,
        )
    }
}

private fun MdImporter.Parsed.freeze(): MdImporter.Parsed = copy(
    dimensions = dimensions.toList(),
    habits = habits.map {
        it.copy(
            repeat = it.repeat.copy(
                weekdays = it.repeat.weekdays.toSet(),
                monthDays = it.repeat.monthDays.toSet(),
                yearMonths = it.repeat.yearMonths.toSet(),
            ),
            values = it.values.toMap(),
        )
    },
    tasks = tasks.map { it.copy(values = it.values.toMap()) },
    plans = plans.map { it.copy(values = it.values.toMap()) },
    settings = settings.toMap(),
    problems = problems.toList(),
)

private fun sha256(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString("") { "%02x".format(it) }

/** 导出文件里的唯一时间戳：带本地时区偏移，精确到秒。 */
internal fun exportTimestamp(): String =
    java.time.OffsetDateTime.now()
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX"))

/**
 * upsert 判重用到的表 → **它自己的主键列名**。
 *
 * `dimensions` 的主键是 `key` 而不是 `id`。早期把列名写死在 SQL 里，
 * 导入含维度数值的条目时抛 `no such column: id` 并让应用崩溃，
 * 而干跑报告是只读的、不会预演落库，所以看不出来。
 * 把映射收在这里，调用点只报表名，不会再有人传错列名。
 */
internal val UPSERT_KEY_COLUMN: Map<String, String> = mapOf(
    "items" to "id",
    "dimensions" to "key",
)

internal fun rowExistsSql(table: String): String {
    val column = UPSERT_KEY_COLUMN[table]
        ?: error("未登记判重主键列的表：$table")
    return "SELECT 1 FROM $table WHERE $column = ? LIMIT 1"
}

/** 维度与节假日的读（导出与干跑都要用）。 */
object DimensionSnapshot {
    fun of(db: SupportSQLiteDatabase) =
        cumulo.data.repo.DimensionsRepository(db).all()

    fun keysOf(db: SupportSQLiteDatabase): Set<String> = of(db).map { it.key }.toSet()
}

