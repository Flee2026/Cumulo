package cumulo.ui.pages

import cumulo.core.model.Item
import cumulo.core.model.Occurrence
import cumulo.core.model.displayStatus

/** Soft-deleted parents keep their history in storage, but do not appear in the schedule. */
internal fun buildScheduleItemRows(
    timelineItems: List<Item>,
    occurrences: List<Occurrence>,
    itemByScheduleId: Map<String, Item>,
    values: Map<String, Map<String, Double>>,
    secondOf: (Occurrence) -> Int,
): List<ItemRow> {
    val taskRows = timelineItems.filter { it.deletedAt == null }.map {
        ItemRow(it, values[it.id].orEmpty(), occurrenceId = null)
    }
    val occurrenceRows = occurrences.mapNotNull { occurrence ->
        val item = itemByScheduleId[occurrence.scheduleId]
            ?.takeIf { it.deletedAt == null } ?: return@mapNotNull null
        ItemRow(
            item = item,
            values = values[item.id].orEmpty(),
            occurrenceId = occurrence.id,
            occurrenceMinute = occurrence.localMinute,
            occurrenceStatus = occurrence.status.displayStatus(),
            occurrenceSecond = secondOf(occurrence),
        )
    }
    // Retain the existing tie-breakers when an occurrence is moved to an occupied minute.
    return (taskRows + occurrenceRows).sortedWith(
        compareBy<ItemRow>({ it.minuteOfDay }, { it.item.createdAt }, { it.key }),
    )
}
