package cumulo.ui.pages

import cumulo.core.scheduling.RepeatSpec
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HabitRepeatDraftTest {
    @Test fun `title time and dimension edits preserve every original repeat field`() {
        val originals = listOf(
            RepeatSpec(days = 2, weekdays = setOf(DayOfWeek.MONDAY)),
            RepeatSpec(years = 2, months = 3, days = 100, monthDays = setOf(1, 31)),
            RepeatSpec(years = 5, weekdays = setOf(DayOfWeek.FRIDAY), monthDays = setOf(3), yearMonths = setOf(2, 12)),
            RepeatSpec(months = 120),
        )
        for (original in originals) assertSame(original, HabitRepeatDraft.from(original).value())
    }

    @Test fun `pressing the selected mode leaves mixed rules untouched`() {
        val original = RepeatSpec(days = 100, weekdays = setOf(DayOfWeek.MONDAY), monthDays = setOf(2))
        val draft = HabitRepeatDraft.from(original)
        val unchanged = draft.selectMode(draft.mode)
        assertSame(original, unchanged.value())
    }

    @Test fun `a deliberate mode change rebuilds only the selected frequency`() {
        val original = RepeatSpec(days = 2, weekdays = setOf(DayOfWeek.MONDAY), yearMonths = setOf(2))
        val daily = HabitRepeatDraft.from(original).selectMode(RepeatMode.DAILY)
        assertEquals(RepeatSpec.daily(), daily.value())
        val monthly = daily.selectMode(RepeatMode.MONTHLY).toggleMonthDay(20)
        assertEquals(RepeatSpec(monthDays = setOf(20)), monthly.value())
    }

    @Test fun `changing a visible selector rebuilds the edited mode`() {
        val original = RepeatSpec(days = 2, weekdays = setOf(DayOfWeek.MONDAY))
        val edited = HabitRepeatDraft.from(original).toggleWeekday(DayOfWeek.TUESDAY.value)
        assertEquals(RepeatSpec(weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY)), edited.value())
    }

    @Test fun `large imported interval values survive until a day input edit`() {
        for (value in listOf(0, 99, 100, 366, 100_000, Int.MAX_VALUE)) {
            val original = RepeatSpec(years = value, months = value, days = value)
            val draft = HabitRepeatDraft.from(original)
            assertEquals(original, draft.value())
        }
    }

    @Test fun `editing days replaces legacy year and month intervals without approximation`() {
        val original = RepeatSpec(years = 200, months = 300, days = 400)
        val draft = HabitRepeatDraft.from(original)
        assertEquals("200 年、300 个月、400 天", draft.intervalSummary())
        assertEquals("", draft.dayIntervalInput())
        assertEquals(RepeatSpec(days = 401), draft.intervalDays(401).value())
    }

    @Test fun `day intervals accept only positive values through 9999`() {
        for (value in listOf(1, 9999)) {
            assertEquals(RepeatSpec(days = value), HabitRepeatDraft.from(null)
                .selectMode(RepeatMode.CUSTOM).intervalDays(value).value())
        }
        for (value in listOf(0, 10000)) {
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                HabitRepeatDraft.from(null).selectMode(RepeatMode.CUSTOM).intervalDays(value)
            }
        }
    }

    @Test fun `day input normalization removes non digits and enforces the upper bound`() {
        assertEquals("", normalizeDayIntervalInput(""))
        assertEquals("1", normalizeDayIntervalInput("1a天"))
        assertEquals("12", normalizeDayIntervalInput("0012"))
        assertEquals("9999", normalizeDayIntervalInput("10000"))
        assertEquals("9999", normalizeDayIntervalInput("999999999999999999999"))
    }

    @Test fun `new habits default to daily and yearly selection keeps months and dates`() {
        val fresh = HabitRepeatDraft.from(null)
        assertEquals(RepeatSpec.daily(), fresh.value())
        val yearly = fresh.selectMode(RepeatMode.YEARLY).toggleYearMonth(4).toggleMonthDay(15)
        assertEquals(RepeatSpec(years = 1, yearMonths = setOf(4), monthDays = setOf(15)), yearly.value())
        assertEquals(RepeatSpec(days = 1), fresh.selectMode(RepeatMode.CUSTOM).value())
    }
    @Test fun `yearly month and day selection actually schedules future occurrences`() {
        val rule = HabitRepeatDraft.from(null).selectMode(RepeatMode.YEARLY)
            .toggleYearMonth(12).toggleMonthDay(31).value()
        val anchor = java.time.LocalDate.of(2026, 1, 1)
        org.junit.Assert.assertTrue(rule.matches(anchor, java.time.LocalDate.of(2026, 12, 31)))
        org.junit.Assert.assertTrue(rule.matches(anchor, java.time.LocalDate.of(2027, 12, 31)))
        org.junit.Assert.assertFalse(rule.matches(anchor, java.time.LocalDate.of(2027, 11, 30)))
    }

}
