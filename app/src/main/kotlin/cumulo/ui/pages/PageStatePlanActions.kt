package cumulo.ui.pages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cumulo.core.command.AdjustDimension
import cumulo.core.command.UpsertItem
import cumulo.core.command.newItem
import cumulo.core.model.ItemKind
import cumulo.core.plan.PlanTable
import cumulo.core.rules.Constants

/**
 * 新建一条计划。**表格存在 `items.note` 的编码里**（见 [PlanTable]）。
 *
 * 刻意与日程气泡互不重叠：计划条目是"想达成的目标"，它不施加维度数值，
 * 也不进时间线。两者混成一张表会让"完成了"与"做到了"变成同一个词。
 */
internal suspend fun PageState.createPlan(title: String, table: PlanTable) {
    val now = System.currentTimeMillis()
    val item = newItem(
        id = java.util.UUID.randomUUID().toString(),
        title = title,
        kind = ItemKind.PLAN,
        subtype = null,
        nowUtcMs = now,
    ).copy(note = table.encode())
    sink.record(UpsertItem(item = item, dimensionValues = emptyMap(), schedule = null))
    reload()
}

/** 改写某条计划的表格（增删行列、改单元格都走它）。 */
internal suspend fun PageState.updatePlanTable(itemId: String, table: PlanTable) {
    val existing = withContext(Dispatchers.IO) { itemsRepo.byId(itemId) } ?: return
    sink.record(
        UpsertItem(
            item = existing.copy(
                note = table.encode(),
                updatedAt = System.currentTimeMillis(),
            ),
            dimensionValues = itemsRepo.dimensionValues(itemId),
            schedule = null,
        ),
    )
    reload()
}

/** 某条计划的表格。没有 note 或解不出来时退回默认 2×2（用户仍可编辑）。 */
internal fun PageState.planTableOf(item: ItemRow): PlanTable =
    PlanTable.decode(item.item.note) ?: PlanTable.default()

// ── 维度（计划页内改） ──────────────────────────────────────────────

internal suspend fun PageState.renameDimension(key: String, name: String) {
    dimRepo.rename(key, name)
    reload()
}

/**
 * 把维度总值设到 [value]（长按 `Lv.n` 或百分比分别触发）。
 *
 * 写 delta 事件而不是 UPDATE `dimension_state`：总值必须能从事件流重建。
 * 已经等于目标值时不写 0 差值事件。
 */
internal suspend fun PageState.setDimensionTotal(key: String, value: Double) {
    val target = value.coerceIn(0.0, Constants.DIMENSION_TOTAL_MAX)
    val current = dimensionTotals[key] ?: 0.0
    val delta = Constants.quantize(target - current)
    if (delta == 0.0) return
    sink.record(
        AdjustDimension(
            dimensionKey = key,
            delta = delta,
            occurredAtUtc = System.currentTimeMillis(),
            tzName = java.time.ZoneId.systemDefault().id,
            clientOpId = "adjust:$key:${java.util.UUID.randomUUID()}",
        ),
    )
    reload()
}

internal suspend fun PageState.deleteDimension(key: String) {
    // 外键 ON DELETE CASCADE 会一并清掉该维度上的数值与累计值——
    // 这是刻意的：留下一堆没有维度定义的数值，用户无法解释它们。
    dimRepo.delete(key)
    reload()
}

/**
 * 新增维度。**只收名字**——key 在这里生成。
 *
 * 需求原文：「不要恢复……维度 key/颜色输入」。让用户填内部键会把实现细节
 * 摆到面前，而 key 填错会让导入回来的文件认不出这个维度（key 是历史数据的关联键）。
 * 颜色已经不是维度属性，新增维度不再分配色值。
 *
 * key 规则：`dim_N`，N 从当前维度数起逐个试到没被占用为止
 * （出厂五个是 body/mind/lang/soc/econ，不占数字档）。
 */
internal suspend fun PageState.addDimension(name: String) {
    val trimmed = name.trim()
    if (trimmed.isBlank()) return
    var n = dimensions.size + 1
    val usedKeys = dimensions.mapTo(HashSet()) { it.key }
    while ("dim_$n" in usedKeys) n++
    val next = (dimensions.maxOfOrNull { it.sortOrder } ?: 0) + 10
    dimRepo.add("dim_$n", trimmed, next)
    reload()
}
