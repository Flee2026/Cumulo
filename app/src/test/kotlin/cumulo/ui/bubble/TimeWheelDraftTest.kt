package cumulo.ui.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeWheelDraftTest {
    @Test fun `all six simultaneous wheel callback orders preserve the full chosen time`() {
        val events: List<(TimeWheelDraft) -> TimeWheelDraft> = listOf(
            { it.withHour(23) }, { it.withMinute(59) }, { it.withSecond(58) },
        )
        for (first in events.indices) for (second in events.indices) for (third in events.indices) {
            if (setOf(first, second, third).size != 3) continue
            var draft = TimeWheelDraft(9 * 60 + 5, 42)
            // The same callback instances read and update the shared draft immediately,
            // without a composition between the events.
            val callbacks = events.map { update -> { draft = update(draft) } }
            callbacks[first]()
            callbacks[second]()
            callbacks[third]()
            assertEquals(TimeWheelDraft(1439, 58), draft)
        }
    }

    @Test fun `successive changes to one wheel preserve the latest other wheel fields`() {
        var draft = TimeWheelDraft(9 * 60 + 5, 42)
        val hourPick: (Int) -> Unit = { draft = draft.withHour(it) }
        val minutePick: (Int) -> Unit = { draft = draft.withMinute(it) }
        val secondPick: (Int) -> Unit = { draft = draft.withSecond(it) }
        hourPick(10)
        minutePick(30)
        hourPick(11)
        secondPick(12)
        minutePick(31)
        assertEquals(TimeWheelDraft(11 * 60 + 31, 12), draft)
    }

    @Test fun `external time snapshot becomes the base for subsequent wheel changes`() {
        var draft = TimeWheelDraft(9 * 60 + 5, 42).withHour(10)
        // MinuteWheelPicker re-keys its shared draft whenever either external value changes.
        draft = TimeWheelDraft(16 * 60 + 20, draft.second)
        draft = draft.withMinute(21)
        assertEquals(TimeWheelDraft(16 * 60 + 21, 42), draft)
        draft = TimeWheelDraft(draft.minute, 3)
        draft = draft.withHour(17)
        assertEquals(TimeWheelDraft(17 * 60 + 21, 3), draft)
    }

    @Test fun `midnight and end of day update without carrying into adjacent fields`() {
        assertEquals(TimeWheelDraft(0, 0), TimeWheelDraft(1439, 59)
            .withSecond(0).withMinute(0).withHour(0))
        assertEquals(TimeWheelDraft(1439, 59), TimeWheelDraft(0, 0)
            .withHour(23).withMinute(59).withSecond(59))
    }
}
