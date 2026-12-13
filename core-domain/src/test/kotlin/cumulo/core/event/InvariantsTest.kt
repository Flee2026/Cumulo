package cumulo.core.event

import cumulo.core.model.BehaviorEvent
import cumulo.core.model.Deltas
import cumulo.core.model.DimensionTotals
import cumulo.core.model.EventSource
import cumulo.core.model.SubjectKind
import cumulo.core.model.fold
import cumulo.core.model.foldFrom
import cumulo.core.rules.Constants
import cumulo.core.rules.DimensionValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Collections
import java.util.Random

/**
 * 剩下仍然成立的不变式。经验引擎删除后，I1–I8 里只有四条还站得住：
 *
 * | 旧不变式 | 状态 |
 * |---|---|
 * | I1 事件不可变 | ✅ 保留（本文件 + `LedgerImmutabilityTest`） |
 * | I2 状态 = fold(按 seq 排序的事件) | ✅ 保留 |
 * | I3 归属日由 (occurred_at, tz) 可重算 | ✅ 保留（`DayBoundaryTest`） |
 * | I4 幂等键唯一 | ✅ 保留（`IdempotencyTest`） |
 * | I5 seq 严格递增 | ✅ 保留 |
 * | I6 daily 日唯一 | ❌ 随 `direction` 字段与连续天数删除 |
 * | I7 单维日上限 | ❌ 截断会静默吃掉用户填的数字 |
 * | I8 rule_version 单调 | ❌ 已无规则版本可言 |
 *
 * ### I2 现在必须断言"逐位相等"而不是"在容差内接近"
 *
 * `foldFrom` 每一步都过 [Constants.quantize]，所以 `foldFrom(前段, 后段)`
 * 与 `fold(全部)` 的结果不是近似相等，而是**逐位相等**。
 * 这条差别就是"投影可以随时从事件重建、也可以从任意切分点续算"的前提——
 * 一旦某一步漏了量化，切分点算出来的累计值会与全量重算在第 7 位上分岔。
 */
class InvariantsTest {

    private companion object {
        const val SEED = 42L
        const val COUNT = 2_000
        val DIMS = listOf("body", "emo", "mind", "act", "lang")
        val TZ = "Asia/Shanghai"
    }

    /** 固定种子：失败必须可复现，随机测试不能是"薛定谔的绿"。 */
    private fun batch(seed: Long = SEED, n: Int = COUNT): List<BehaviorEvent> {
        val rnd = Random(seed)
        return (0 until n).map { i ->
            // 每个事件 0..2 个维度，值带 3 位小数：量级刻意压在 ±50，
            // 使累计值远离 double 在 1e-6 网格上的精度边界。
            val dims = linkedMapOf<String, Double>()
            repeat(1 + rnd.nextInt(2)) {
                dims[DIMS[rnd.nextInt(DIMS.size)]] = (rnd.nextInt(-50_000, 50_000)) / 1000.0
            }
            BehaviorEvent(
                id = "ev$i", seq = i + 1L,
                occurredAt = 1_800_000_000_000L + i * 1_000L,
                recordedAt = 1_800_000_000_000L + i * 1_000L,
                tzName = TZ, localDate = "2027-09-20",
                source = EventSource.values()[rnd.nextInt(EventSource.values().size)],
                subjectKind = SubjectKind.ITEM,
                subjectId = "item${rnd.nextInt(20)}",
                deltas = DimensionValue.normalizeDeltas(dims),
                idempotencyKey = "k$i",
            )
        }
    }

    @Test
    fun `I2 全量 fold 等于从空基线 foldFrom`() {
        val events = batch()
        assertEquals(fold(events), foldFrom(DimensionTotals(), events),
            "全量折叠与从空基线折叠必须给出同一个对象状态")
    }

    @Test
    fun `I2 分段续算等于一次全量——逐位相等，不是近似`() {
        val events = batch()
        val whole = fold(events)
        val rnd = Random(SEED + 1L)

        repeat(50) {
            val cut = rnd.nextInt(events.size + 1)
            val staged = foldFrom(fold(events.take(cut)), events.drop(cut))
            assertEquals(whole, staged, "切分点 $cut 的续算结果与全量不一致")
        }
    }

    @Test
    fun `I2 fold 对输入顺序不敏感`() {
        val events = batch()
        val whole = fold(events)
        // 打乱输入：fold 自己按 seq 排序，所以结果必须不变。
        // 不变就意味着"重建投影"与"读缓存"给出同一个值。
        repeat(20) {
            val shuffled = events.toMutableList()
            Collections.shuffle(shuffled, Random(SEED + 2L + it))
            assertEquals(whole, fold(shuffled), "第 $it 次打乱后 fold 结果变了")
        }
    }

    @Test
    fun `I5 seq 排序后严格递增且无空洞`() {
        val events = batch()
        val shuffled = events.toMutableList()
        Collections.shuffle(shuffled, Random(SEED + 3L))
        val sorted = shuffled.sortedBy { it.seq }
        for (i in 1 until sorted.size) {
            assertTrue(sorted[i].seq > sorted[i - 1].seq,
                "seq 在 ${sorted[i - 1].seq} → ${sorted[i].seq} 处未严格递增")
        }
        assertEquals((1L..COUNT.toLong()).toList(), sorted.map { it.seq },
            "seq 必须是 1..N 且不重复：重建投影的 ORDER BY seq 依赖这一点")
    }

    @Test
    fun `I1 折叠绝不修改事件——结构与引用都不变`() {
        val events = batch()
        // 深拷贝：deltas 用新的 LinkedHashMap，否则"结构相同"只是同一个对象自比。
        val deepCopy = events.map { it.copy(deltas = LinkedHashMap(it.deltas)) }
        val deltasRefs = events.map { it.deltas }

        val before = fold(events)

        assertEquals(deepCopy, events, "折叠不得改动事件的任何字段")
        for (i in events.indices) {
            assertTrue(events[i].deltas === deltasRefs[i],
                "事件 ${events[i].id} 的 deltas map 被就地改写了：不可变事件连内部容器都不许动")
        }
        // 幂等：同一批事件折两次得到同一结果（也是"折叠无副作用"的旁证）
        assertEquals(before, fold(events))
    }

    @Test
    fun `I1 事件的所有字段都是 final`() {
        val mutable = BehaviorEvent::class.java.declaredFields
            .filter { !java.lang.reflect.Modifier.isFinal(it.modifiers) }
            .map { it.name }
        assertTrue(mutable.isEmpty(),
            "BehaviorEvent 出现可变字段：$mutable——I1 会从保证退化成约定")
    }

    @Test
    fun `归一化 + 反复折叠不丢精度`() {
        // 这是 I2 敢宣称"逐位相等"的根据：每一步的量化都是无损的舍入，
        // 不是累计的截断。若某一步改成 `total + delta` 不量化，
        // 下面的"逐次折叠 == 一次性求和"就会在长批次上分岔。
        val events = batch()
        val folded = fold(events)

        val direct = LinkedHashMap<String, Double>()
        for (dim in folded.values.keys) {
            direct[dim] = Constants.quantize(events.sumOf { it.deltas[dim] ?: 0.0 })
        }
        assertEquals(direct, folded.values,
            "${COUNT} 条逐次折叠的结果与一次性量化求和不等：某一步漏了量化或量化口径不一致")

        // 机制检查：折叠的每个中间值都必须落在 6 位网格上，
        // 所以"再量化一次同一个值"不会改变它——这正是上面那条相等得以成立的前提。
        // 若把 quantize 从 fold 里拿掉，中间值会带着浮点尾差往下传，
        // 而 q(q(x)) == q(x) 这条幂等性正是把"近似相等"变成"逐位相等"的东西。
        for ((dim, total) in folded.values) {
            assertEquals(total, Constants.quantize(total), 0.0, "$dim 的累计值必须已在网格上")
            assertEquals(Constants.quantize(total), Constants.quantize(Constants.quantize(total)), 0.0,
                "quantize 必须幂等，否则重复折叠会逐次漂移：$dim")
        }
    }

    @Test
    fun `空事件流给出空状态`() {
        val s = fold(emptyList())
        assertEquals(emptyMap<String, Double>(), s.values)
        assertEquals(0.0, s.of("body"), 0.0)
        assertTrue(!s.hasEverRecorded("body"), "从未记过 ≠ 累计为 0：前者是空白，后者是事实")
    }

    @Test
    fun `hasEverRecorded 区分「累计 0」与「从未记过」`() {
        // 撤销两次可以把累计打回 0，但"这个维度记过"这件事必须仍然为真。
        val events = listOf(
            ev(1, linkedMapOf("body" to 5.0)),
            ev(2, linkedMapOf("body" to -5.0)),
        )
        val s = fold(events)
        assertEquals(0.0, s.of("body"), 0.0, "一加一减必须精确归零")
        assertTrue(s.hasEverRecorded("body"), "记过就不能被抹掉")
        assertTrue(!s.hasEverRecorded("mind"))
    }

    @Test
    fun `deltas 编解码后折叠结果不变`() {
        // 事件经 md 导出再导入，`deltas` 要经过 encode → decode 一圈；
        // 若这一圈改了值，累计值就会与"没导入过"的库对不上。
        val events = batch(n = 300)
        val reloaded = events.map {
            it.copy(deltas = Deltas.decode(Deltas.encode(it.deltas)))
        }
        assertEquals(fold(events), fold(reloaded))
    }

    private fun ev(seq: Long, deltas: Map<String, Double>) = BehaviorEvent(
        id = "e$seq", seq = seq, occurredAt = 1_800_000_000_000L + seq,
        recordedAt = 1_800_000_000_000L + seq, tzName = TZ, localDate = "2027-09-20",
        source = EventSource.USER, subjectKind = SubjectKind.ITEM, subjectId = "item1",
        deltas = deltas, idempotencyKey = "k$seq",
    )
}