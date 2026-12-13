package cumulo.core.scheduling

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RepeatSpecYearMonthsTest {

    @Test
    fun `selected months and dates match once per year`() {
        val anchor = LocalDate.of(2026, 1, 1)
        val spec = RepeatSpec(years = 1, yearMonths = setOf(1, 12), monthDays = setOf(25))

        assertTrue(spec.matches(anchor, LocalDate.of(2026, 1, 25)))
        assertTrue(spec.matches(anchor, LocalDate.of(2026, 12, 25)))
        assertTrue(spec.matches(anchor, LocalDate.of(2027, 12, 25)))
        assertFalse(spec.matches(anchor, LocalDate.of(2026, 2, 25)))
        assertFalse(spec.matches(anchor, LocalDate.of(2026, 12, 26)))
    }

    @Test
    fun `empty date selection uses the anchor day in selected months`() {
        val anchor = LocalDate.of(2026, 1, 15)
        val spec = RepeatSpec(years = 1, yearMonths = setOf(3, 9))

        assertTrue(spec.matches(anchor, LocalDate.of(2026, 3, 15)))
        assertFalse(spec.matches(anchor, LocalDate.of(2026, 3, 16)))
        assertFalse(spec.matches(anchor, LocalDate.of(2026, 4, 15)))
    }
}
