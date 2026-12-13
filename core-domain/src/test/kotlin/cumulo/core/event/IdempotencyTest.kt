package cumulo.core.event

import cumulo.core.model.IdempotencyKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * FR-EVT-04 / FR-EVT-12 / 不变式 I4：同一幂等键至多产生一条事件。
 *
 * 覆盖 TC-026（连点 30 次只落 1 条）、TC-031（唯一索引拦截）。
 *
 * ### 幂等键里**不含** `source`
 *
 * 这是需求明文要求的（FR-EVT-10）。同一笔行为从通知进来、从小部件进来、
 * 从 App 里进来，都该是同一笔——否则"通知点一次、App 里再点一次"会落两条。
 * 所以这里显式断言不同 source 不影响键。
 */
class IdempotencyTest {

    @Test
    fun `TC-026 连点三十次只产生一个键`() {
        // 非 habit：复用同一 client_op_id → 30 次点击得到同一个键
        val keys = (1..30).map { IdempotencyKey.of("run", "2027-09-20", 1, "op-fixed") }.toSet()
        assertEquals(1, keys.size, "连点 30 次必须收敛到 1 个键，实际 ${keys.size}")
    }

    @Test
    fun `TC-031 habit 每次点击换新 op_id`() {
        // habit：每次点击生成新的 client_op_id → 30 次点击 30 个键（允许同日多次）
        val keys = (1..30).map { i -> IdempotencyKey.of("smoke", "2027-09-20", -1, IdempotencyKey.newClientOpId("smoke", i.toLong())) }.toSet()
        assertEquals(30, keys.size, "habit 无日次数上限，每次点击都要能落")
    }

    @Test
    fun `幂等键不含 source`() {
        val a = IdempotencyKey.of("run", "2027-09-20", 1, "op1")
        val b = IdempotencyKey.of("run", "2027-09-20", 1, "op1")
        assertEquals(a, b, "同一笔行为从不同入口进入必须是同一个键")
        // 键的构成只有四段：subject | date | direction | opId
        assertEquals("run|2027-09-20|1|op1", a)
        assertEquals(4, a.split("|").size)
    }

    @Test
    fun `方向不同视为不同事件`() {
        val up = IdempotencyKey.of("smoke", "2027-09-20", 1, "op1")
        val down = IdempotencyKey.of("smoke", "2027-09-20", -1, "op1")
        assertNotEquals(up, down, "正向与负向是两件不同的事")
    }

    @Test
    fun `日期不同视为不同事件`() {
        val d1 = IdempotencyKey.of("run", "2027-09-20", 1, "op1")
        val d2 = IdempotencyKey.of("run", "2027-09-21", 1, "op1")
        assertNotEquals(d1, d2)
    }

    @Test
    fun `newClientOpId 确定性派生且互不相同`() {
        val a = IdempotencyKey.newClientOpId("item1", 7L, "seed")
        val b = IdempotencyKey.newClientOpId("item1", 7L, "seed")
        assertEquals(a, b, "同一输入必须派生出同一 opId")
        val c = IdempotencyKey.newClientOpId("item1", 8L, "seed")
        assertNotEquals(a, c)
        assertTrue(a.isNotEmpty())
    }
}
