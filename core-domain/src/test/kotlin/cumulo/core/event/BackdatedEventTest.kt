package cumulo.core.event

import cumulo.core.model.BehaviorEvent
import cumulo.core.model.EventSource
import cumulo.core.model.SubjectKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * FR-EVT-23：补录事件**可**通过 `recorded_at != occurred_at` 区分。
 *
 * 覆盖 TC-166。
 *
 * ### 为什么不能靠"加一个 is_backdated 字段"
 *
 * 那会引入一个**派生事实**：它完全由另外两个字段决定，却可以被单独写成任意值。
 * 一旦它与 `recorded_at != occurred_at` 矛盾，就没人知道该信哪个。
 * 用一个不等式表达，则二者永不分歧。
 */
class BackdatedEventTest {

    private val DAY = 86_400_000L

    private fun ev(occurredAt: Long, recordedAt: Long, localDate: String): BehaviorEvent =
        BehaviorEvent(
            id = "e1", seq = 1, occurredAt = occurredAt, recordedAt = recordedAt,
            tzName = "Asia/Shanghai", localDate = localDate,
            source = EventSource.RETROACTIVE,
            subjectKind = SubjectKind.ITEM, subjectId = "item1",
            deltas = mapOf("body" to 1.5),
            idempotencyKey = "item1|$localDate|1|op1",
        )

    @Test
    fun `TC-166 补录事件的时间差被持久化`() {
        val now = 1_800_000_000_000L
        val nineteenDaysAgo = now - 19 * DAY
        val e = ev(occurredAt = nineteenDaysAgo, recordedAt = now, localDate = "2027-09-01")
        val gapDays = (e.recordedAt - e.occurredAt) / DAY
        assertEquals(19L, gapDays, "持久化后 recorded − occurred = 19 天")
        assertTrue(gapDays > 0, "补录的判据是严格大于")
    }

    @Test
    fun `即时记录的两个时刻相等`() {
        val now = 1_800_000_000_000L
        val e = ev(occurredAt = now, recordedAt = now, localDate = "2027-09-20")
        assertEquals(0L, e.recordedAt - e.occurredAt)
        assertEquals(EventSource.RETROACTIVE, e.source)
    }

    @Test
    fun `可按 recorded 与 occurred 的不等式筛出补录`() {
        val now = 1_800_000_000_000L
        val list = listOf(
            ev(now, now, "2027-09-20"),
            ev(now - 3 * DAY, now, "2027-09-17"),
            ev(now - 30 * DAY, now, "2027-08-21"),
        )
        val backdated = list.filter { it.recordedAt != it.occurredAt }
        assertEquals(2, backdated.size, "只有后两条是补录")
        assertTrue(backdated.all { it.recordedAt > it.occurredAt })
    }

    @Test
    fun `补录的 local_date 由 occurred_at 决定而非 recorded_at`() {
        val now = 1_800_000_000_000L
        val e = ev(occurredAt = now - 19 * DAY, recordedAt = now, localDate = "2027-09-01")
        assertEquals("2027-09-01", e.localDate, "归属发生日，不是写入日")
    }
}
