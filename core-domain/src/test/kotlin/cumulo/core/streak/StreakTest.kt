package cumulo.core.streak

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * 连续天数的边界。
 *
 * 这些边界都对应过真实缺陷：`computeContinuity` 曾经 `return sorted.size`
 * （条目数当连续天数），不会崩、不会报错，只会显示一个**看起来合理**的错数字。
 */
class StreakTest {

    private val today = LocalDate.of(2026, 10, 16)

    @Test
    fun `空集连续为 0`() {
        assertEquals(0, StreakCalculator.continuity(emptySet(), today))
    }

    @Test
    fun `今天完成时连续含今天`() {
        val dates = setOf("2026-10-16", "2026-10-15", "2026-10-14")
        assertEquals(3, StreakCalculator.continuity(dates, today))
    }

    @Test
    fun `今天未完成不算断`() {
        // 昨天与前天连续，今天才早上——连续仍是 2，不是 0。
        val dates = setOf("2026-10-15", "2026-10-14")
        assertEquals(2, StreakCalculator.continuity(dates, today))
    }

    @Test
    fun `断档前的日子不计入`() {
        // 10-14 缺，所以 10-13 之前虽然完成过也不计入。
        val dates = setOf("2026-10-16", "2026-10-15", "2026-10-13", "2026-10-12")
        assertEquals(2, StreakCalculator.continuity(dates, today))
    }

    @Test
    fun `跨月连续`() {
        val dates = setOf("2026-10-01", "2026-09-30", "2026-09-29")
        assertEquals(3, StreakCalculator.continuity(dates, LocalDate.of(2026, 10, 1)))
    }

    @Test
    fun `连续天数不会超过总完成天数`() {
        val dates = setOf("2026-10-16", "2026-10-10")
        assertEquals(1, StreakCalculator.continuity(dates, today))
    }

}
