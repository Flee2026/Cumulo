package cumulo.ui.pages

import cumulo.core.calendar.Holidays
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class CalendarToneTest {
    private val today = LocalDate.of(2026, 11, 6)
    @Test fun `past dates dim before festival coloring`() {
        assertEquals(CalendarTone.PAST, calendarTone(today.minusDays(1), today, Holidays.DeclaredDays(), true))
    }
    @Test fun `ordinary weekends and makeup workdays use normal date color`() {
        assertEquals(CalendarTone.NORMAL, calendarTone(today.plusDays(1), today, Holidays.DeclaredDays(), false))
        val work = Holidays.DeclaredDays(offDays = listOf(Holidays.DeclaredDay("调休", false, Holidays.KIND_WORKDAY)))
        assertEquals(CalendarTone.NORMAL, calendarTone(today, today, work, false))
    }
    @Test fun `only explicit holidays and festivals receive semantic date color`() {
        val holiday = Holidays.DeclaredDays(offDays = listOf(Holidays.DeclaredDay("假日", true, Holidays.KIND_HOLIDAY)))
        assertEquals(CalendarTone.HOLIDAY, calendarTone(today, today, holiday, false))
        assertEquals(CalendarTone.FESTIVAL, calendarTone(today, today, holiday, true))
    }

    @Test fun `year wheel stays within ten years of the current year and clamps at calendar limits`() {
        assertEquals(2016..2036, calendarYearRange(2026))
        assertEquals(1..11, calendarYearRange(1))
        assertEquals(9989..9999, calendarYearRange(9999))
        assertEquals(1, calendarYearRange(1).first)
        assertEquals(9999, calendarYearRange(9999).last)
    }

    @Test fun `displayed years beyond the current year range open at the nearest allowed year`() {
        val range = calendarYearRange(2026)
        assertEquals(2016, calendarPickerYear(1990, range))
        assertEquals(2036, calendarPickerYear(2040, range))
        assertEquals(2030, calendarPickerYear(2030, range))
    }

    @Test fun `today ring uses a dark neutral in light theme and bright neutral in dark theme`() {
        assertEquals(0xFF202020.toInt(), calendarRingColor(false, 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), true))
        assertEquals(0xFFFFFFFF.toInt(), calendarRingColor(false, 0xFF000000.toInt(), 0xFF000000.toInt(), false))
    }

    @Test fun `selected ring color takes priority over the today neutral`() {
        assertEquals(
            0xFF000000.toInt(),
            calendarRingColor(true, 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), lightSurface = false),
        )
    }
}
