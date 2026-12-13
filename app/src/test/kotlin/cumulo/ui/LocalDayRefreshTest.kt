package cumulo.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDayRefreshTest {
    @Test
    fun delayTargetsTheNextLocalMidnight() {
        val zone = ZoneId.of("Asia/Singapore")
        val now = LocalDate.of(2026, 12, 13).atTime(23, 59, 30).atZone(zone).toInstant()

        assertEquals(30_250L, millisUntilNextLocalDate(now, zone))
    }

    @Test
    fun delayUsesTheNextCalendarDayAcrossDaylightSavingTransitions() {
        val zone = ZoneId.of("America/New_York")
        val now = LocalDate.of(2026, 3, 8).atTime(1, 30).atZone(zone).toInstant()

        assertEquals(21 * 60 * 60 * 1000L + 30 * 60 * 1000L + 250L,
            millisUntilNextLocalDate(now, zone))
    }

    @Test
    fun delayIsPositiveAtMidnight() {
        val zone = ZoneId.of("Asia/Singapore")
        val midnight = LocalDate.of(2026, 12, 13).atStartOfDay(zone).toInstant()

        assertTrue(millisUntilNextLocalDate(midnight, zone) > 0)
    }

    @Test
    fun dateFollowingAdvancesTodayButPreservesAnOlderSelectedDate() {
        val yesterday = LocalDate.of(2026, 12, 13)
        val today = yesterday.plusDays(1)

        assertEquals(today, selectedDateAfterLocalDayChange(yesterday, yesterday, today))
        assertEquals(yesterday.minusDays(2),
            selectedDateAfterLocalDayChange(yesterday.minusDays(2), yesterday, today))
    }
}
