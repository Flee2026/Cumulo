package cumulo.core.model

import cumulo.core.rules.Constants

/**
 * 不可变行为事实 —— 全系统唯一地基。
 *
 * 状态 = `fold(events sorted by seq)`。写入后不可改、不可删；更正只能追加反向事件。
 *
 * ### 只剩这些字段的原因
 *
 * 原事件有 17 个字段，其中 9 个是经验引擎的副产物：
 * `direction`（正负号已落在 `deltas` 的值上）、`metricValue`/`semantic`/`unit`/`amount`
 * （计量体系整体退役）、`ratio`/`deltaValue`（都能由 `deltas` 推出）、
 * `capReason`（不再有上限可截）、`ruleVersion`（没有规则版本可言）。
 *
 * 留着它们的代价不只是列宽：每个字段都要求写入方决定"这条要不要填"，
 * 而答案永远是"不用填"，于是多出的列全是 NULL 或默认值——
 * **默认值是给"读代码的人"看的，NULL 才是真实状态**。
 */
data class BehaviorEvent(
    val id: String,                 // ULID，客户端离线生成
    val seq: Long,                  // 写入序号（严格递增、不可复用），重建 ORDER BY seq
    val occurredAt: Long,           // UTC ms，用户声明的发生时刻
    val recordedAt: Long,           // 写入时刻；≠ occurredAt 即补录
    val tzName: String,
    val localDate: String,          // YYYY-MM-DD
    val source: EventSource,        // 仅审计，不参与幂等
    val subjectKind: SubjectKind,
    val subjectId: String,
    /** 各维度**实际施加**的数值，正负号在值上。空 map 表示"什么都没填"。 */
    val deltas: Map<String, Double>,
    val idempotencyKey: String,
    val ownerId: String = "local",
)

enum class SubjectKind { ITEM, PLAN, DIMENSION }

enum class EventSource { USER, NOTIFICATION, RETROACTIVE, IMPORT, SYSTEM }

/**
 * 从事件流折叠出的状态。**它永远是派生值**：不落库、不缓存成快照。
 *
 * 相比原来少了 `value`/`streak`/`bestStreak`/`achievements`：
 * 没有经验衰减就没有"价值"，没有断签奖惩就没有连续天数，没有成就就没有解锁集合。
 * 剩下的只有一件事——**各维度加了多少**。
 */
data class DimensionTotals(
    val values: Map<String, Double> = emptyMap(),
) {
    fun of(key: String): Double = values[key] ?: 0.0

    /** 至少被记过一次。区分"累计 0"与"从未记过"——前者是事实，后者是空白。 */
    fun hasEverRecorded(key: String): Boolean = values.containsKey(key)
}

/**
 * I2：状态 = `fold(events sorted by seq, init)`。
 *
 * 投影可以随时从事件重建，也可以从任意切分点续算——只要每步都经
 * [Constants.quantize] 钉到 6 位网格，`foldFrom(前段, 后段)` 与 `fold(全部)`
 * 才是**逐位相等**，而不是"在容差内接近"。
 */
fun fold(events: List<BehaviorEvent>): DimensionTotals =
    foldFrom(DimensionTotals(), events)

fun foldFrom(base: DimensionTotals, events: List<BehaviorEvent>): DimensionTotals {
    if (events.isEmpty()) return base
    val values = LinkedHashMap(base.values)
    for (e in events.sortedBy { it.seq }) {
        for ((dim, delta) in e.deltas) {
            values[dim] = Constants.quantize((values[dim] ?: 0.0) + delta)
        }
    }
    return DimensionTotals(values)
}
