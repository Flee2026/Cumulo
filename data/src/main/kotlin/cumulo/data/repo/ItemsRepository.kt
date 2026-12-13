package cumulo.data.repo

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype

/** SQLite 单条语句的绑定参数上限通常为 999；留出余量。 */
private const val BIND_BATCH = 500

/**
 * `items` 的读取与写入。
 *
 * ### 时间放在条目上，而不是排期里
 *
 * 一次性气泡的日期与时刻存在 `items.due_date` / `due_minute`；
 * 只有**会重复**的习惯才走 `schedules` + `occurrences`。
 * 理由见 `cumulo.core.model.Item` 的类注释——给一次性任务造一条 `COUNT=1` 的
 * RRULE 再生成一条 occurrence，换不来能力，只会让"这条气泡的时间为什么在两个地方"
 * 变成新的 bug 温床。
 */
class ItemsRepository(private val db: SupportSQLiteDatabase) {

    fun byId(id: String): Item? =
        db.query("SELECT * FROM items WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToNext()) read(c) else null
        }

    /** 批量按 id 取条目；超过 SQLite 绑定上限时分批。 */
    fun itemsByIds(ids: Collection<String>): Map<String, Item> {
        if (ids.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Item>(ids.size)
        for (chunk in ids.distinct().chunked(BIND_BATCH)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.query(
                "SELECT * FROM items WHERE id IN ($placeholders)",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val item = read(c)
                    out[item.id] = item
                }
            }
        }
        return out
    }

    /** 全部未删除条目。删除是软删除（`deleted_at`），回收站里还能恢复。 */
    fun all(): List<Item> =
        db.query("SELECT * FROM items WHERE deleted_at IS NULL ORDER BY created_at, rowid").use { c ->
            val out = ArrayList<Item>()
            while (c.moveToNext()) out += read(c)
            out
        }

    /** 习惯：会重复的那一类（不含回收站里的）。 */
    fun habits(): List<Item> =
        db.query(
            "SELECT * FROM items WHERE kind = 'task' AND task_subtype = 'habit'" +
                " AND deleted_at IS NULL ORDER BY created_at",
        ).use { c ->
            val out = ArrayList<Item>()
            while (c.moveToNext()) out += read(c)
            out
        }

    /** 计划任务表条目。**刻意与日程气泡互不重叠**——上色状态各管各的。 */
    fun plans(): List<Item> =
        db.query(
            "SELECT * FROM items WHERE kind = 'plan' AND deleted_at IS NULL ORDER BY created_at",
        ).use { c ->
            val out = ArrayList<Item>()
            while (c.moveToNext()) out += read(c)
            out
        }

    /**
     * 某一天落在时间线上的气泡（不重复任务）。
     *
     * 只有 `due_minute IS NOT NULL` 的才算时间线气泡——**没有时刻的是待办**，
     * 它们进「待办」分段，不进时间线。
     */
    fun timelineOf(localDate: String): List<Item> =
        db.query(
            """
            SELECT * FROM items
             WHERE kind = 'task' AND task_subtype = 'todo'
               AND due_date = ? AND due_minute IS NOT NULL AND parent_id IS NULL
               AND deleted_at IS NULL
             ORDER BY due_minute, due_second
            """.trimIndent(),
            arrayOf(localDate),
        ).use { c ->
            val out = ArrayList<Item>()
            while (c.moveToNext()) out += read(c)
            out
        }

    /**
     * 待办列表：**没有时刻的**任务；已完成的保留，并排到未完成之后。
     *
     * ⚠⚠ 这里有一个真机查出来的坑，改之前必须读完。
     *
     * 症状：**新建并保存的任务在待办页里看不到。**
     *
     * 原因是两个查询的条件互不相交：
     * - 这里要 `due_minute IS NULL`（没有时刻 = 待办）
     * - [timelineOf] 要 `due_minute IS NOT NULL`（有时刻 = 时间线上的一个点）
     *
     * 而「新建」走的是快捷添加：它把 `due_date` 设为**今天**、`due_minute` 设为 `null`。
     * 于是这条数据同时不满足两边——它**存在库里**，界面上**哪儿都没有**。
     * 用户看到的是"保存了，然后它消失了"。
     *
     * 修法：**待办的定义是「没有时刻」，不再是「没有日期」。**
     * `due_date IS NULL` 那一条被去掉了，于是"今天有一件没定时刻的事"会出现在待办页，
     * 而"日期 + 时刻"仍然只出现在时间线上（[timelineOf] 的条件没动）。
     *
     * 为什么不反过来改 `timelineOf`（让 `due_minute IS NULL` 也进时间线）：
     * 那会把所有待办都塞进时间线，而时间线是按时刻排的——
     * 一堆"没有时刻"的条目在按时刻排的列表里没有位置可放。
     * 待办就该在待办页。
     *
     * ⚠ 子任务（`parent_id IS NOT NULL`）仍然排除：它们挂在父气泡下面，
     * 在待办页单开一份会让同一条事情出现两次。
     */
    fun todos(localDate: String): List<Item> =
        db.query(
            """
            SELECT * FROM items
             WHERE kind = 'task' AND task_subtype = 'todo'
               AND due_minute IS NULL AND parent_id IS NULL
               AND (due_date IS NULL OR due_date = ?)
               AND deleted_at IS NULL
             ORDER BY CASE WHEN status = 'done' THEN 1 ELSE 0 END,
                      due_date IS NULL DESC, sort_order DESC, created_at DESC
            """.trimIndent(),
            arrayOf(localDate),
        ).use { c ->
            val out = ArrayList<Item>()
            while (c.moveToNext()) out += read(c)
            out
        }

    /** Dated one-time root tasks, including completed and untimed tasks. */
    fun taskDatesIn(from: String, to: String): Set<String> = db.query(
        "SELECT DISTINCT due_date FROM items WHERE kind = 'task' AND task_subtype = 'todo'" +
            " AND parent_id IS NULL AND deleted_at IS NULL AND due_date BETWEEN ? AND ?",
        arrayOf(from, to),
    ).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    /**
     * 区间内每天**有时刻的一次性任务数**（计划数）。
     *
     * 只数 `due_minute IS NOT NULL` 的：没有时刻的是待办，它不属于"某一天的安排"。
     * 回收站里的条目不计入。
     */
    fun plannedCountsByDate(from: String, to: String): Map<String, Int> =
        db.query(
            "SELECT due_date, COUNT(*) AS n FROM items" +
                " WHERE kind = 'task' AND task_subtype = 'todo'" +
                " AND due_minute IS NOT NULL AND due_date BETWEEN ? AND ?" +
                " AND deleted_at IS NULL GROUP BY due_date",
            arrayOf(from, to),
        ).use { c ->
            val out = LinkedHashMap<String, Int>()
            while (c.moveToNext()) out[c.getString(0)] = c.getInt(1)
            out
        }

    /** Match repeated titles in the same order as Markdown/JSON export; rowid breaks exact ties. */
    fun importRows(kind: String, subtype: String?): List<Pair<String, String>> =
        db.query(
            "SELECT title, id FROM items WHERE kind = ?" +
                (if (subtype != null) " AND task_subtype = ?" else "") +
                " AND deleted_at IS NULL ORDER BY " +
                (if (kind == "task" && subtype == "todo") "sort_order, " else "") +
                "created_at, rowid",
            if (subtype != null) arrayOf(kind, subtype) else arrayOf(kind),
        ).use { c ->
            val out = ArrayList<Pair<String, String>>()
            while (c.moveToNext()) out += c.getString(0) to c.getString(1)
            out
        }

    /** 某一天的子任务：父在当天、自身无日期。 */
    fun subtasksOf(parentIds: Collection<String>): Map<String, List<Item>> {
        if (parentIds.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, MutableList<Item>>()
        for (chunk in parentIds.distinct().chunked(BIND_BATCH)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.query(
                "SELECT * FROM items WHERE parent_id IN ($placeholders) AND deleted_at IS NULL" +
                    " ORDER BY created_at",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val item = read(c)
                    val parentId = item.parentId ?: continue
                    val bucket = out.getOrPut(parentId) { ArrayList<Item>() }
                    bucket.add(item)
                }
            }
        }
        return out
    }

    /** 写入（upsert）。`version` 每次 +1，供乐观并发。 */
    fun upsert(item: Item) {
        db.execSQL(
            """
            INSERT INTO items (id, owner_id, kind, task_subtype, title, note, status,
                               parent_id, due_date, due_minute, due_second, created_at, updated_at, version,
                               deleted_at, sort_order)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,1,?,
                    CASE WHEN ? = 1 AND ? = 0
                         THEN COALESCE((SELECT MAX(sort_order) + 1 FROM items
                                        WHERE kind = 'task' AND task_subtype = 'todo'
                                          AND deleted_at IS NULL), 0)
                         ELSE ? END)
            ON CONFLICT(id) DO UPDATE SET
                title = excluded.title,
                note = excluded.note,
                status = excluded.status,
                parent_id = excluded.parent_id,
                due_date = excluded.due_date,
                due_minute = excluded.due_minute,
                due_second = excluded.due_second,
                -- 删除态**刻意不在这里更新**：编辑一条还在回收站里的条目
                -- 不该把它悄悄恢复；恢复只有一个入口（restoreSubtree）。
                --
                -- 类别也必须跟着写：编辑习惯时把"无重复"降级成待办、或把待办
                -- 升级成习惯，只改 `kind`/`task_subtype` 而不写它们，会让这条记录
                -- 在两个页面上同时出现（`todos()` 按 subtype 查，`habits()` 也按它查）。
                kind = excluded.kind,
                task_subtype = excluded.task_subtype,
                updated_at = excluded.updated_at,
                version = items.version + 1
            """.trimIndent(),
            arrayOf<Any?>(
                item.id, item.ownerId, item.kind.name.lowercase(), item.taskSubtype?.name?.lowercase(),
                item.title, item.note, item.status.name.lowercase(),
                item.parentId, item.dueDate, item.dueMinute, item.dueSecond,
                item.createdAt, item.updatedAt, item.deletedAt,
                if (item.kind == ItemKind.TASK && item.taskSubtype == TaskSubtype.TODO) 1 else 0,
                item.sortOrder, item.sortOrder,
            ),
        )
    }

    fun setStatus(id: String, status: ItemStatus, atMs: Long) {
        db.execSQL(
            "UPDATE items SET status = ?, updated_at = ? WHERE id = ?",
            arrayOf<Any?>(status.name.lowercase(), atMs, id),
        )
    }

    /**
     * 按传入顺序重写待办序号：列表第一条序号最大。
     *
     * 只改 `sort_order`，不改日期/时刻/状态。一个事务写完，
     * 避免中途失败留下“一半旧序、一半新序”。
     */
    fun setTodoOrder(ids: List<String>) {
        if (ids.isEmpty()) return
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            ids.forEachIndexed { index, id ->
                db.execSQL(
                    "UPDATE items SET sort_order = ?, updated_at = ? WHERE id = ?" +
                        " AND kind = 'task' AND task_subtype = 'todo'",
                    arrayOf<Any?>(ids.size - index, now, id),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * 回收站的顶层条目（回收站列表按任务 / 习惯 / 计划分组）。
     *
     * 只取**删除根**：子任务随父一起进回收站，把子任务也列出来等于同一条事情
     * 出现两次，而恢复其中一条会留下一条"父还在回收站、子已经回来"的半截状态。
     * 判定标准：自身已删除且父指针为空或父未删除。
     */
    fun trashRoots(): List<Item> =
        db.query(
            """
            SELECT i.* FROM items i
             LEFT JOIN items p ON p.id = i.parent_id
             WHERE i.deleted_at IS NOT NULL
               AND (i.parent_id IS NULL OR p.deleted_at IS NULL)
             ORDER BY i.deleted_at DESC, i.created_at
            """.trimIndent(),
        ).use { c ->
            val out = ArrayList<Item>()
            while (c.moveToNext()) out += read(c)
            out
        }

    /** 维度数值。**空 = 该维度记 0**，与"填了 0"不可区分。 */
    fun dimensionValues(itemId: String): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        db.query(
            "SELECT dimension_key, value FROM item_dimensions WHERE item_id = ? ORDER BY dimension_key",
            arrayOf(itemId),
        ).use { c ->
            while (c.moveToNext()) {
                val v = c.doubleOrNull("value") ?: continue
                if (v != 0.0) out[c.string("dimension_key")] = v
            }
        }
        return out
    }

    /** 批量取维度数值，避免列表页 N+1 查询。 */
    fun dimensionValuesOf(itemIds: Collection<String>): Map<String, Map<String, Double>> {
        if (itemIds.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, MutableMap<String, Double>>()
        for (chunk in itemIds.distinct().chunked(BIND_BATCH)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.query(
                "SELECT item_id, dimension_key, value FROM item_dimensions" +
                    " WHERE item_id IN ($placeholders) ORDER BY item_id, dimension_key",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val v = c.doubleOrNull("value") ?: continue
                    if (v == 0.0) continue
                    out.getOrPut(c.string("item_id")) { LinkedHashMap() }[c.string("dimension_key")] = v
                }
            }
        }
        return out
    }

    /** 覆盖写某条目的维度数值。值 0 的行**不写**，保持"没填就是没填"。 */
    fun putDimensionValues(itemId: String, values: Map<String, Double>) {
        db.delete("item_dimensions", "item_id = ?", arrayOf(itemId))
        for ((key, raw) in values) {
            if (raw == 0.0) continue
            db.execSQL(
                "INSERT INTO item_dimensions (item_id, dimension_key, value) VALUES (?,?,?)",
                arrayOf<Any?>(itemId, key, raw),
            )
        }
    }

    private fun read(c: android.database.Cursor) = Item(
        id = c.string("id"),
        kind = enumOf(c.string("kind"), ItemKind.TASK),
        taskSubtype = c.blankToNull("task_subtype")?.let { enumOf(it, TaskSubtype.TODO) },
        title = c.string("title"),
        note = c.blankToNull("note"),
        status = enumOf(c.string("status"), ItemStatus.PENDING),
        parentId = c.blankToNull("parent_id"),
        dueDate = c.blankToNull("due_date"),
        dueMinute = c.intOrNull("due_minute"),
        dueSecond = c.intOrNull("due_second"),
        createdAt = c.longOrNull("created_at") ?: 0L,
        updatedAt = c.longOrNull("updated_at") ?: 0L,
        version = c.intOrNull("version") ?: 1,
        ownerId = c.stringOrNull("owner_id") ?: "local",
        deletedAt = c.longOrNull("deleted_at"),
        sortOrder = c.intOrNull("sort_order") ?: 0,
    )
}

/**
 * 字符串 → 枚举，带兜底。
 *
 * 兜底而不是抛异常：库里存的值是过去版本留下的，
 * 让一条历史脏数据把整个列表页变成崩溃页，比把它按默认态显示糟糕得多。
 */
internal inline fun <reified T : Enum<T>> enumOf(raw: String, fallback: T): T =
    enumValues<T>().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: fallback
