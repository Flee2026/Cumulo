package cumulo.ui.pages

import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarCollapseTest {
    @Test fun `upward input consumes calendar height first and leaves remainder for list`() {
        assertEquals(-40f, calendarScrollConsumption(-100f, 40f, 200f, false, false), 0f)
        assertEquals(-10f, calendarScrollConsumption(-10f, 40f, 200f, false, false), 0f)
        assertEquals(0f, calendarScrollConsumption(-100f, 0f, 200f, false, false), 0f)
    }

    @Test fun `downward input reveals only at list top and stops at full height`() {
        assertEquals(0f, calendarScrollConsumption(100f, 40f, 200f, false, false), 0f)
        assertEquals(100f, calendarScrollConsumption(100f, 40f, 200f, true, false), 0f)
        assertEquals(20f, calendarScrollConsumption(100f, 180f, 200f, true, false), 0f)
        assertEquals(0f, calendarScrollConsumption(100f, 200f, 200f, true, false), 0f)
    }

    @Test fun `calendar task drag lock consumes no input in either direction`() {
        val calendar = CalendarCollapseState(true)
        calendar.fullHeight = 200f
        assertEquals(-50f, calendar.consume(-50f), 0f)
        calendar.freeze()
        assertEquals(0f, calendar.consume(-100f), 0f)
        assertEquals(0f, calendar.consume(100f), 0f)
        assertEquals(150f, calendar.visibleHeight, 0f)
        calendar.draggingTask = false
        assertEquals(50f, calendar.consume(100f), 0f)
    }

    @Test fun `settlement uses fraction for slow gestures and direction for deliberate flings`() {
        assertFalse(calendarSettleExpanded(.49f, 0f, false))
        assertTrue(calendarSettleExpanded(.5f, 0f, false))
        assertFalse(calendarSettleExpanded(.1f, 900f, false))
        assertTrue(calendarSettleExpanded(.9f, -900f, false))
        assertFalse(calendarSettleExpanded(.1f, 1599f, true))
        assertTrue(calendarSettleExpanded(.1f, 1600f, true))
        assertFalse(calendarSettleExpanded(.9f, -1600f, true))
    }

    @Test fun `positive finger velocity opens and negative finger velocity closes`() {
        assertTrue(calendarSettleExpanded(.1f, 1601f, true))
        assertFalse(calendarSettleExpanded(.9f, -1601f, true))
        assertTrue(calendarSettleExpanded(.7f, 1599f, true))
        assertFalse(calendarSettleExpanded(.3f, -1599f, true))
    }

    @Test fun `nested scroll delta and velocity preserve finger direction`() {
        assertEquals(25f, calendarFingerDeltaFromScroll(25f), 0f)
        assertEquals(-25f, calendarFingerDeltaFromScroll(-25f), 0f)
        assertEquals(651f, calendarFingerVelocityFromScroll(651f), 0f)
        assertEquals(-651f, calendarFingerVelocityFromScroll(-651f), 0f)
        assertTrue(calendarSettleExpanded(.2f, calendarFingerVelocityFromScroll(1601f), true))
        assertFalse(calendarSettleExpanded(.8f, calendarFingerVelocityFromScroll(-1601f), true))
    }

    @Test fun `partial collapse consumes only its remaining height and can expand back`() {
        val calendar = CalendarCollapseState(true)
        calendar.fullHeight = 240f
        assertEquals(-60f, calendar.consume(-60f), 0f)
        assertEquals(180f, calendar.visibleHeight, 0f)
        assertEquals(60f, calendar.consume(60f, atTop = true), 0f)
        assertEquals(240f, calendar.visibleHeight, 0f)
    }

    @Test fun `downward gesture waits for list top and crosses symmetric threshold`() {
        val calendar = CalendarCollapseState(false)
        calendar.gestureThresholdPx = 120f
        assertEquals(0f, calendar.gestureDelta(40f, atTop = false), 0f)
        assertEquals(0f, calendar.gestureDelta(40f, atTop = true), 0f)
        assertFalse(calendar.gestureActivated)
        assertEquals(0f, calendar.gestureDelta(79.9f, atTop = true), 0f)
        assertFalse(calendar.gestureActivated)
        assertEquals(0f, calendar.gestureDelta(.1f, atTop = true), 0f)
        assertFalse(calendar.gestureActivated)
        assertEquals(.035f, calendar.gestureDelta(.1f, atTop = true), .001f)
        assertTrue(calendar.gestureActivated)
        assertEquals(.35f, calendar.gestureDelta(1f, atTop = true), .001f)
        calendar.resetDownwardPull()
        assertFalse(calendar.downwardPullActivated)
        assertEquals(0f, calendar.downwardPullDelta(119.9f, atTop = true), 0f)
    }

    @Test fun `upward gesture has its own threshold and reversal restarts activation`() {
        val calendar = CalendarCollapseState(true)
        calendar.gestureThresholdPx = 120f
        assertEquals(0f, calendar.gestureDelta(-120f), 0f)
        assertFalse(calendar.gestureActivated)
        assertEquals(-.35f, calendar.gestureDelta(-1f), .001f)
        assertTrue(calendar.gestureActivated)
        assertEquals(0f, calendar.gestureDelta(1f, atTop = true), 0f)
        assertFalse(calendar.gestureActivated)
        assertEquals(0f, calendar.gestureDelta(-120f), 0f)
        assertFalse(calendar.gestureActivated)
        assertEquals(-.35f, calendar.gestureDelta(-1f), .001f)
        assertTrue(calendar.gestureActivated)
    }

    @Test fun `calendar pull constants apply one strong threshold and resistance in both directions`() {
        assertEquals(120f, CalendarCollapseState.GESTURE_THRESHOLD_DP, 0f)
        assertEquals(.35f, CalendarCollapseState.DRAG_RESISTANCE, 0f)
        assertEquals(1600f, CalendarCollapseState.FLING_THRESHOLD_DP_PER_SECOND, 0f)
    }

    @Test fun `timeline and todos share status filter without changing all day source rows`() {
        fun row(id: String, status: ItemStatus) = ItemRow(Item(
            id = id, kind = ItemKind.TASK, taskSubtype = TaskSubtype.TODO,
            title = id, status = status, createdAt = 0L, updatedAt = 0L,
        ), emptyMap())
        val rows = listOf(row("pending", ItemStatus.PENDING), row("done", ItemStatus.DONE))
        assertTrue(filterScheduleRows(rows, TimelineFilter.ALL) === rows)
        assertEquals(listOf("pending"), filterScheduleRows(rows, TimelineFilter.PENDING).map { it.item.id })
        assertEquals(listOf("done"), filterScheduleRows(rows, TimelineFilter.DONE).map { it.item.id })
        assertEquals(2, rows.size)
    }
}
