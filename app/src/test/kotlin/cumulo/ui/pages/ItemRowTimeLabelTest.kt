package cumulo.ui.pages

import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemRowTimeLabelTest {
    @Test fun `occurrence label uses timestamp seconds in schedule anchor zone`() {
        val dueAtUtc = Instant.parse("2026-11-06T01:00:42Z").toEpochMilli()
        assertEquals(42, occurrenceSecondAt(dueAtUtc, "Asia/Shanghai"))
        assertEquals(0, occurrenceSecondAt(dueAtUtc - 42_000, "Asia/Shanghai"))
    }

    @Test fun `moved occurrence seconds override repeat rule seconds`() {
        val item = Item(
            id = "habit",
            kind = ItemKind.TASK,
            taskSubtype = TaskSubtype.HABIT,
            title = "习惯",
            dueMinute = 9 * 60,
            dueSecond = 42,
            createdAt = 0L,
            updatedAt = 0L,
        )
        val row = ItemRow(
            item = item,
            values = emptyMap(),
            occurrenceId = "occurrence",
            occurrenceMinute = 9 * 60,
            occurrenceStatus = ItemStatus.PENDING,
            occurrenceSecond = 0,
        )
        assertEquals("09:00", row.timeLabel)
        assertEquals("09:00:42", row.copy(occurrenceSecond = 42).timeLabel)
    }
}
