package cumulo.ui.pages

import cumulo.core.model.Item
import cumulo.core.model.ItemStatus

/** 一行气泡。`occurrenceId` 非空表示它是习惯的当天实例。 */
data class ItemRow(
    val item: Item,
    val values: Map<String, Double>,
    val occurrenceId: String? = null,
    /**
     * 习惯实例的时刻。
     *
     * 习惯的条目行**没有** `due_minute`——会重复的事把时间存在排期上
     * （`schedules.start_local`），落到某一天时再生成 occurrence 的
     * `local_minute`。所以时间线上的习惯行必须从实例取时刻，
     * 否则它既没有时刻标签，又会被排到所有有时刻的任务之后。
     */
    val occurrenceMinute: Int? = null,
    /**
     * 习惯实例的状态。
     *
     * **完成态以实例为准，不以条目为准**：条目行是"这条习惯是什么"，跨全部日期共享；
     * 一天做完不该让其他天的实例一起显示成已完成。`occurrenceId == null` 时
     * 这条字段无意义（一次性任务的状态就在条目上）。
     */
    val occurrenceStatus: ItemStatus = ItemStatus.PENDING,
    /** Seconds from this occurrence's due timestamp; unlike the item, this may be rescheduled. */
    val occurrenceSecond: Int? = null,
) {
    /** The current occurrence overrides the habit's recurring seed time. */
    val scheduledMinute: Int?
        get() = if (occurrenceId != null) occurrenceMinute ?: item.dueMinute
        else item.dueMinute ?: occurrenceMinute

    /** 时间线排序键：没有时刻的排最后。 */
    val minuteOfDay: Int get() = scheduledMinute ?: 24 * 60

    /**
     * 行在时间线里的稳定键：条目 id + 实例 id。
     *
     * 为什么带实例：同一条习惯一天可能有不止一个实例（一天两练）。
     * 只按条目 id 会让两个实例在列表里互相覆盖。
     */
    val key: String get() = item.id + (occurrenceId ?: "")

    val timeLabel: String?
        get() = scheduledMinute?.let {
            cumulo.core.time.LocalDateResolver.timeLabel(
                it,
                if (occurrenceId != null) occurrenceSecond ?: 0 else item.dueSecond ?: 0,
            )
        }

    /** 界面上的完成态：有实例看实例，没实例看条目。 */
    val isDone: Boolean
        get() = if (occurrenceId != null) occurrenceStatus == ItemStatus.DONE
        else item.status == ItemStatus.DONE

    /** 气泡卡片显示的完成态。有实例时只信实例，避免条目旧状态污染其他日期。 */
    val displayStatus: ItemStatus
        get() = if (occurrenceId != null) occurrenceStatus else item.status
}

internal fun occurrenceSecondAt(dueAtUtc: Long, anchorTimezone: String): Int =
    cumulo.core.time.LocalDateResolver.atZone(dueAtUtc, anchorTimezone).second
