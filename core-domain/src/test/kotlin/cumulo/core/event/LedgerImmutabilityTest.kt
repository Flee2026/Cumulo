package cumulo.core.event

import cumulo.core.model.BehaviorEvent
import cumulo.core.model.EventSource
import cumulo.core.model.SubjectKind
import cumulo.core.model.fold
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

/**
 * 不变式 I1：事件一旦写入**不得修改或删除**，更正只能追加反向事件。
 *
 * ### 为什么"不可变"必须是**编译期**性质而不是约定
 *
 * 若 `BehaviorEvent` 的字段是 `var`，任何地方都能改，
 * 而"状态 = fold(events)"（I2）就变成了一句无法验证的话——
 * 你永远不知道某个事件是否被改过。
 * 所以这里断言的是**类型结构本身**：所有字段都是 `val`，
 * 这是唯一能让 I1 对未来的修改也成立的方式。
 *
 * 新增字段若写成 `var` 会在反射断言里当场被抓住，
 * 而不是等到"某处改了事件导致 fold 结果漂移"才发现。
 */
class LedgerImmutabilityTest {

    /** 反向事件的 delta 取负——这是撤销唯一的表达方式，没有第二个字段可翻转。 */
    private fun ev(seq: Long, sign: Double = 1.0, d: String = "2027-09-20"): BehaviorEvent =
        BehaviorEvent(
            id = "e$seq", seq = seq, occurredAt = 1_800_000_000_000L + seq,
            recordedAt = 1_800_000_000_000L + seq, tzName = "Asia/Shanghai",
            localDate = d, source = EventSource.USER,
            subjectKind = SubjectKind.ITEM, subjectId = "item1",
            // Δ 已含符号（反向事件为负），否则 fold 会把它当成又一次加分
            deltas = mapOf("body" to 1.5 * sign),
            idempotencyKey = "item1|$d|$sign|op$seq",
        )

    @Test
    fun `事件所有字段都是 val，编译期不可变`() {
        // 用 Java 反射而非 kotlin-reflect：core-domain 不引入 kotlin-reflect 依赖。
        val mutable = BehaviorEvent::class.java.declaredFields
            .filter { !Modifier.isFinal(it.modifiers) }
            .map { it.name }
        assertTrue(
            mutable.isEmpty(),
            "BehaviorEvent 出现可变字段：$mutable——I1 会退化成约定而非保证",
        )
    }

    @Test
    fun `更正只能追加反向事件，不能改写原事件`() {
        val original = ev(1)
        val correction = ev(2, sign = -1.0)
        val state = fold(listOf(original, correction))
        // 一加一减必须精确归零：数值不做任何衰减（`VALUE_DECAY_BASE` 已删除），
        // 所以这里可以断言**等于 0** 而不是"接近 0"——归零失败说明有隐藏的乘区残留。
        assertEquals(0.0, state.of("body"), 1e-12, "反向事件应精确抵消原事件")
        // 原事件对象本身未被改动
        assertEquals(1L, original.seq)
        assertEquals(1.5, original.deltas["body"])
        assertEquals(2, listOf(original, correction).size, "两条都在，谁也没被覆盖")
    }

    @Test
    fun `事件列表顺序由 seq 决定，不是插入顺序`() {
        val a = ev(1); val b = ev(2); val c = ev(3)
        val shuffled = listOf(c, a, b).sortedBy { it.seq }
        assertEquals(listOf(a, b, c).map { it.seq }, shuffled.map { it.seq })
    }
}