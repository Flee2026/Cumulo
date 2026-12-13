package cumulo.ui.pages

import cumulo.core.scheduling.RepeatSpec
import java.time.DayOfWeek

internal enum class RepeatMode(val label: String) {
    DAILY("每天"), WEEKLY("每周"), MONTHLY("每月"), YEARLY("每年"), CUSTOM("间隔"),
}

/** Imported rules can combine selectors. Preserve them until a frequency control changes. */
internal data class HabitRepeatDraft private constructor(
    private val original: RepeatSpec?,
    val mode: RepeatMode,
    val years: Int,
    val months: Int,
    val days: Int,
    val weekdays: Set<Int>,
    val monthDays: Set<Int>,
    val yearMonths: Set<Int>,
    private val edited: Boolean = false,
) : java.io.Serializable {
    val preservesOriginal: Boolean get() = !edited && original != null

    fun value(): RepeatSpec = if (!edited && original != null) original else when (mode) {
        RepeatMode.DAILY -> RepeatSpec.daily()
        RepeatMode.WEEKLY -> RepeatSpec(weekdays = weekdays.map(DayOfWeek::of).toSet())
        RepeatMode.MONTHLY -> RepeatSpec(monthDays = monthDays)
        RepeatMode.YEARLY -> RepeatSpec(years = 1, yearMonths = yearMonths, monthDays = monthDays)
        RepeatMode.CUSTOM -> RepeatSpec(years = years, months = months, days = days)
    }

    fun selectMode(next: RepeatMode): HabitRepeatDraft = if (mode == next) this else copy(
        mode = next, years = if (next == RepeatMode.YEARLY) 1 else 0, months = 0,
        days = if (next == RepeatMode.CUSTOM) 1 else 0,
        weekdays = emptySet(), monthDays = emptySet(), yearMonths = emptySet(), edited = true,
    )

    fun intervalDays(days: Int): HabitRepeatDraft {
        require(days in 1..9999)
        return if (years == 0 && months == 0 && days == this.days) this
        else copy(years = 0, months = 0, days = days, edited = true)
    }

    fun toggleWeekday(day: Int) = copy(weekdays = weekdays.toggled(day), edited = true)
    fun toggleMonthDay(day: Int) = copy(monthDays = monthDays.toggled(day), edited = true)
    fun toggleYearMonth(month: Int) = copy(yearMonths = yearMonths.toggled(month), edited = true)
    fun dayIntervalInput(): String = days.takeIf { years == 0 && months == 0 && it in 1..9999 }
        ?.toString().orEmpty()

    fun intervalSummary(): String? {
        if (years == 0 && months == 0 && days in 0..9999) return null
        return listOfNotNull(
            years.takeIf { it > 0 }?.let { "$it 年" },
            months.takeIf { it > 0 }?.let { "$it 个月" },
            days.takeIf { it > 0 }?.let { "$it 天" },
        ).takeIf { it.isNotEmpty() }?.joinToString("、")
    }

    companion object {
        fun from(repeat: RepeatSpec?): HabitRepeatDraft = HabitRepeatDraft(
            original = repeat,
            mode = when {
                repeat == null -> RepeatMode.DAILY
                repeat.weekdays.isNotEmpty() -> RepeatMode.WEEKLY
                repeat.yearMonths.isNotEmpty() -> RepeatMode.YEARLY
                repeat.monthDays.isNotEmpty() -> RepeatMode.MONTHLY
                repeat.days == 1 && repeat.years == 0 && repeat.months == 0 -> RepeatMode.DAILY
                repeat.years > 0 || repeat.months > 0 || repeat.days > 0 -> RepeatMode.CUSTOM
                else -> RepeatMode.DAILY
            },
            years = repeat?.years ?: 0, months = repeat?.months ?: 0, days = repeat?.days ?: 0,
            weekdays = repeat?.weekdays?.map { it.value }?.toSet().orEmpty(),
            monthDays = repeat?.monthDays.orEmpty(), yearMonths = repeat?.yearMonths.orEmpty(),
        )
    }
}

private fun Set<Int>.toggled(value: Int) = if (value in this) this - value else this + value

internal fun normalizeDayIntervalInput(input: String): String {
    val digits = input.filter { it in '0'..'9' }
    if (digits.isEmpty()) return ""
    val value = digits.toLongOrNull() ?: Long.MAX_VALUE
    return value.coerceAtMost(9999L).toString()
}
