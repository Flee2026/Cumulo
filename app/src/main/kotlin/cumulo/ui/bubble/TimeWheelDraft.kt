package cumulo.ui.bubble

/** Merge wheel events against the latest full time, even before the next composition. */
internal data class TimeWheelDraft(val minute: Int, val second: Int) {
    init {
        require(minute in 0..1439)
        require(second in 0..59)
    }

    val hour: Int get() = minute / 60
    val minutePart: Int get() = minute % 60

    fun withHour(value: Int): TimeWheelDraft {
        require(value in 0..23)
        return copy(minute = value * 60 + minutePart)
    }

    fun withMinute(value: Int): TimeWheelDraft {
        require(value in 0..59)
        return copy(minute = hour * 60 + value)
    }

    fun withSecond(value: Int): TimeWheelDraft = copy(second = value)
}
