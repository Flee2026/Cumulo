package cumulo.ui

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal fun millisUntilNextLocalDate(now: Instant, zone: ZoneId): Long {
    val nextDate = now.atZone(zone).toLocalDate().plusDays(1)
    val nextStart = nextDate.atStartOfDay(zone).toInstant()
    return Duration.between(now, nextStart).toMillis().coerceAtLeast(1L) + 250L
}

internal fun selectedDateAfterLocalDayChange(
    selectedDate: LocalDate,
    previousToday: LocalDate,
    currentToday: LocalDate,
): LocalDate = if (selectedDate == previousToday) currentToday else selectedDate
