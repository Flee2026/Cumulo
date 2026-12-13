package cumulo.ui.pages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cumulo.app.boot.ReconcileScheduler
import cumulo.core.command.CompleteBubble
import cumulo.core.command.Command
import cumulo.core.command.DeleteItem
import cumulo.core.command.PurgeTrashRoots
import cumulo.core.command.RestoreItem
import cumulo.core.command.SetCompletionState
import cumulo.core.command.UndoCompletion
import cumulo.core.command.UpsertItem
import cumulo.core.command.newItem
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.OccurrenceStatus
import cumulo.core.model.TaskSubtype
import cumulo.core.rules.Constants

internal suspend fun PageState.toggleSubtask(itemId: String) {
    val item = withContext(Dispatchers.IO) { itemsRepo.byId(itemId) } ?: return
    sink.record(
        SetCompletionState(
            itemId = itemId,
            complete = item.status != ItemStatus.DONE,
            atUtcMs = System.currentTimeMillis(),
        ),
    )
    reload()
}

// ── 写操作 ──────────────────────────────────────────────────────────

/**
 * 新建一次性气泡。有时刻 → 进时间线；没有 → 进待办。
 *
 * 日期**恒取当前选中日期**：编辑器已经不再问日期（需求：新建一律落在
 * 正在看的那一天）。子任务是例外——它挂在父气泡下，自身不占日期。
 */
internal suspend fun PageState.createBubble(
    title: String,
    minute: Int?,
    values: Map<String, Double>,
    second: Int? = minute?.let { 0 },
    parentId: String? = null,
) {
    val now = System.currentTimeMillis()
    val item = newItem(
        id = java.util.UUID.randomUUID().toString(),
        title = title,
        kind = ItemKind.TASK,
        subtype = TaskSubtype.TODO,
        nowUtcMs = now,
        dueDate = if (parentId == null) selectedDate.toString() else null,
        dueMinute = minute,
        parentId = parentId,
        dueSecond = second,
    )
    sink.record(
        UpsertItem(
            item = item,
            dimensionValues = values,
            schedule = null,     // 一次性气泡不排期——时间就在条目上
        ),
    )
    if (parentId == null && minute != null) {
        ReconcileScheduler.enqueue(context, cold = false)
    }
    reload()
}

/**
 * 编辑一次性气泡：标题 / 日期 / 时刻 / 维度数值。
 *
 * **同一个 id 原地更新**，不是"删旧建新"：删旧建新会让这条气泡
 * 已经完成的事件指向一条不存在的记录（星数还在、气泡没了），
 * 也会让它从原来的日期上消失。
 *
 * 已完成的事件不动：那件事确实发生过。这里改的是"这条是什么安排"。
 */
internal suspend fun PageState.updateBubble(
    itemId: String,
    title: String,
    minute: Int?,
    second: Int?,
    values: Map<String, Double>,
) {
    val existing = withContext(Dispatchers.IO) { itemsRepo.byId(itemId) } ?: return
    // 日期保持原值：编辑不改日期（需求：编辑器删掉了「日期」整段）。
    val item = newItem(
        id = itemId,
        title = title.trim().ifBlank { existing.title },
        kind = ItemKind.TASK,
        subtype = TaskSubtype.TODO,
        nowUtcMs = existing.createdAt,
        dueDate = existing.dueDate,
        dueMinute = minute,
        dueSecond = second,
        parentId = existing.parentId,
    )
    sink.record(
        UpsertItem(
            item = item,
            dimensionValues = values,
            schedule = null,     // 一次性气泡的时间在条目上，不排期
        ),
    )
    // 编辑可能改了时刻，也可能把时刻清空；交给对账判断该注册还是取消。
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

/**
 * 子任务改名：只改标题，保留父级、日期、时刻、完成态与排序。
 *
 * 子任务不占独立的日期/时刻，编辑入口也只提供标题；走 `UpsertItem` 保证
 * 与其它写操作共用同一事务出口，而不是直接 UPDATE items。
 */
internal suspend fun PageState.renameSubtask(row: ItemRow, title: String) {
    val trimmed = title.trim()
    if (trimmed.isEmpty() || trimmed == row.item.title) return
    sink.record(
        UpsertItem(
            item = row.item.copy(
                title = trimmed,
                updatedAt = System.currentTimeMillis(),
            ),
            dimensionValues = row.values,
            schedule = null,
        ),
    )
    reload()
}

/**
 * 完成事件的 `clientOpId`：带该条目的事件计数，撤销后再完成必须换键，
 * 否则命中上一次的完成键而被幂等拦截。
 *
 * 前缀与 `EventsRepository.latestCompletion` 的 marker 是同一份契约：
 * 找不到完成事件，撤销就会静默失效。
 */
internal fun completionOpId(occurrenceId: String?, completionCount: Int): String =
    "complete:${occurrenceId ?: "item"}:$completionCount"

/** 撤销事件的 `clientOpId`：以目标事件 id 为键，重复点击安全。 */
internal fun undoOpId(targetEventId: String): String = "undo:$targetEventId"

/** 已带负 delta 的补偿事件不能再撤销一次，否则累计值会被回退两遍。 */
internal fun canUndo(deltas: Map<String, Double>): Boolean = deltas.values.none { it < 0 }

/**
 * 双向完成开关。
 *
 * 完成用事件计数做 `clientOpId`：撤销会新增一条撤销事件，再完成时必须
 * 生成新键，否则会命中上一次完成键而被幂等拦截。撤销事件本身用目标
 * 事件 id 做键，重复点击安全。
 */
internal suspend fun PageState.toggleDone(row: ItemRow) = setDone(row, !row.isDone)

internal suspend fun PageState.setDone(row: ItemRow, done: Boolean) {
    setDoneBatch(listOf(row), done)
}

internal suspend fun PageState.setDoneBatch(rows: List<ItemRow>, done: Boolean) = withContext(Dispatchers.IO) {
    val changed = rows.distinctBy { it.key }.filter { it.isDone != done }
    if (changed.isEmpty()) return@withContext
    val now = System.currentTimeMillis()
    val zone = java.time.ZoneId.systemDefault().id
    val commands = ArrayList<cumulo.core.command.Command>(changed.size)
    for (row in changed) {
        if (done) {
            val count = eventsRepo.countOfSubject(row.item.id)
            commands += CompleteBubble(
                itemId = row.item.id,
                occurrenceId = row.occurrenceId,
                dimensionValues = row.values,
                occurredAtUtc = now,
                tzName = zone,
                clientOpId = completionOpId(row.occurrenceId, count),
            )
        } else {
            val target = eventsRepo.latestCompletion(row.item.id, row.occurrenceId)
            if (target != null && canUndo(target.deltas)) {
                commands += UndoCompletion(
                    itemId = row.item.id,
                    localDate = target.localDate,
                    targetEventId = target.id,
                    clientOpId = undoOpId(target.id),
                    occurrenceId = row.occurrenceId,
                )
            } else {
                commands += SetCompletionState(
                    itemId = row.item.id,
                    occurrenceId = row.occurrenceId,
                    complete = false,
                    atUtcMs = now,
                )
            }
        }
    }
    sink.recordBatch(commands)
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

internal suspend fun PageState.deleteBatch(itemIds: List<String>) {
    val ids = itemIds.distinct()
    if (ids.isEmpty()) return
    sink.recordBatch(ids.map(::DeleteItem))
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

/** 删除 → 回收站。排期取消、闹钟对掉；条目本身留着，3 天内可恢复。 */
internal suspend fun PageState.delete(itemId: String) {
    sink.record(DeleteItem(itemId = itemId))
    // 排期已取消，但对账要跑一次才知道"现在没有活跃排期了"，
    // 并把注册进系统的闹钟对掉(android_alarms 是文本关联,不在外键链上)。
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

/** Restore selected trash roots as one transaction, then reconcile schedules once. */
internal suspend fun PageState.restoreBatch(itemIds: List<String>) {
    val ids = itemIds.distinct()
    if (ids.isEmpty()) return
    sink.recordBatch(ids.map(::RestoreItem))
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

/**
 * 永久删除回收站里的选中项。一次命令处理全部根：
 * 逐个提交会在中途失败时留下"删了一半"的回收站。
 */
internal suspend fun PageState.purgeTrashRoots(itemIds: List<String>) {
    if (itemIds.isEmpty()) return
    sink.record(PurgeTrashRoots(itemIds = itemIds))
    reload()
}

/** A drop writes the selected date and time together; list state changes only after success. */
internal suspend fun PageState.placeAt(row: ItemRow, date: java.time.LocalDate, minute: Int) {
    val command = placementCommand(row, date, minute) ?: return
    if (row.occurrenceId != null) {
        val occurrence = withContext(Dispatchers.IO) { occRepo.byId(row.occurrenceId) }
            ?: error("Occurrence no longer exists")
        check(occurrence.localDate == date.toString()) { "Occurrence date changed" }
    }
    sink.record(command)
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

/** Build the single persisted change without mutating the displayed source row. */
internal fun placementCommand(
    row: ItemRow,
    date: java.time.LocalDate,
    minute: Int,
    updatedAt: Long = System.currentTimeMillis(),
): Command? {
    require(minute in 0 until Constants.MINUTE_PER_DAY && minute % Constants.MINUTE_STEP == 0)
    val original = row.scheduledMinute
    if (original == minute) return null
    return if (row.occurrenceId != null) {
        cumulo.core.command.RescheduleOccurrence(row.occurrenceId, minute)
    } else {
        UpsertItem(
            item = row.item.copy(dueDate = date.toString(), dueMinute = minute, dueSecond = 0,
                updatedAt = updatedAt),
            dimensionValues = row.values,
            schedule = null,
        )
    }
}
