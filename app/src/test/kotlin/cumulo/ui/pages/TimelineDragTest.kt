package cumulo.ui.pages

import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.TaskSubtype
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineDragTest {
    private val date = LocalDate.of(2026, 11, 6)
    private fun row(minute: Int? = null, second: Int? = null) = ItemRow(Item(
        id = "item", kind = ItemKind.TASK, taskSubtype = TaskSubtype.TODO,
        title = "任务", dueMinute = minute, dueSecond = second ?: minute?.let { 0 }, createdAt = 0L, updatedAt = 0L,
    ), emptyMap())

    @Test fun `five minute slots cover the complete day and clamp boundaries`() {
        assertEquals(0, minuteSlotAt(-100f, 144f))
        assertEquals(1, minuteSlotAt(12f, 144f))
        assertEquals(144, minuteSlotAt(1728f, 144f))
        assertEquals(287, minuteSlotAt(3456f, 144f))
        assertNull(minuteSlotAt(100f, 0f))
        assertNull(minuteSlotAt(Float.NaN, 144f))
    }
    @Test fun `drag viewport stops at the visible parent clip bottom`() {
        assertEquals(420f, visibleDragViewportHeight(700f, 300f, 720f), 0f)
        assertEquals(700f, visibleDragViewportHeight(700f, 300f, 1200f), 0f)
        assertEquals(0f, visibleDragViewportHeight(700f, 900f, 720f), 0f)
        assertEquals(700f, visibleDragViewportHeight(700f, 300f, Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, visibleDragViewportHeight(700f, 300f, Float.NEGATIVE_INFINITY), 0f)
    }
    @Test fun `stationary hold cancel and invalid target never submit`() {
        assertEquals(DropPlan.NoOp, planDrop(null))
        assertEquals(DropPlan.NoOp, planDrop(DragSession(row(), date, 100f, targetSlot = 12)))
        assertEquals(DropPlan.NoOp, planDrop(DragSession(row(), date, 100f, moved = true)))
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f)
        coordinator.geometry(0f, 600f, 0f, 144f)
        coordinator.move(100f)
        coordinator.cancel()
        assertEquals(DropPlan.NoOp, coordinator.finish())
    }
    @Test fun `dropping at original minute preserves precise seconds`() {
        assertEquals(DropPlan.NoOp,
            planDrop(DragSession(row(10 * 60, 42), date, 100f, targetSlot = 120, moved = true)))
    }
    @Test fun `changing a non-grid original minute to either neighboring slot submits`() {
        for (slot in listOf(120, 121)) {
            val plan = planDrop(DragSession(row(10 * 60 + 3, 42), date, 100f,
                targetSlot = slot, moved = true)) as DropPlan.Place
            assertEquals(slot * 5, plan.minute)
        }
    }
    @Test fun `new slot uses selected date snapshot and five minute precision`() {
        val task = row()
        val plan = planDrop(DragSession(task, date, 100f, targetSlot = 287, moved = true)) as DropPlan.Place
        assertEquals(task, plan.row)
        assertEquals(date, plan.date)
        assertEquals(1435, plan.minute)
    }
    @Test fun `release uses current pointer rather than previous frame target`() {
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f)
        coordinator.geometry(0f, 600f, 0f, 144f)
        coordinator.move(44f)
        assertEquals(60, (coordinator.finish() as DropPlan.Place).minute)
        assertEquals(DropPlan.NoOp, coordinator.finish())
    }
    @Test fun `pointer up synchronously stops scrolling and clears the session before submission`() {
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f)
        coordinator.geometry(0f, 600f, 0f, 144f)
        coordinator.move(44f)
        var stopped = 0
        coordinator.attachScrollStop(coordinator.sessionId) { stopped++ }
        assertEquals(500f, coordinator.scrollStep(0.016f, true, true), 0f)

        val plan = coordinator.finish() as DropPlan.Place

        assertEquals(60, plan.minute)
        assertEquals(1, stopped)
        assertEquals(0f, coordinator.scrollVelocity, 0f)
        assertNull(coordinator.session)
        repeat(10) { assertEquals(0f, coordinator.scrollStep(0.016f, true, true), 0f) }
        coordinator.cancel()
        assertEquals(DropPlan.NoOp, coordinator.finish())
        assertEquals(1, stopped)
    }
    @Test fun `releasing outside the viewport cancels the target but stops scrolling immediately`() {
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f)
        coordinator.geometry(0f, 600f, 0f, 144f)
        coordinator.move(600f)
        assertEquals(1000f, coordinator.scrollStep(0.016f, true, true), 0f)
        assertEquals(DropPlan.NoOp, coordinator.finish())
        assertEquals(0f, coordinator.scrollVelocity, 0f)
    }
    @Test fun `cancel and replacement stop only their own frame listeners`() {
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f)
        val first = coordinator.sessionId
        var firstStops = 0
        coordinator.attachScrollStop(first) { firstStops++ }
        coordinator.begin(row(), date.plusDays(1), 100f)
        assertEquals(1, firstStops)
        val second = coordinator.sessionId
        assertTrue(second > first)
        var secondStops = 0
        coordinator.attachScrollStop(second) { secondStops++ }
        coordinator.detachScrollStop(first)
        coordinator.cancel()
        assertEquals(1, secondStops)
        var staleStops = 0
        coordinator.attachScrollStop(first) { staleStops++ }
        assertEquals(1, staleStops)
    }
    @Test fun `source date rows and time geometry are frozen for each session`() {
        val coordinator = AllDayDragCoordinator()
        val other = row(120).copy(item = row(120).item.copy(id = "other"))
        val rows = mutableListOf(other)
        coordinator.begin(row(), date, 100f, rows)
        rows.clear()
        val first = coordinator.freezeLayout(emptyList(), 144f, 56f, 8f, 1f)
        val again = coordinator.freezeLayout(listOf(row(600)), 288f, 90f, 8f, 1f)
        assertTrue(first === again)
        assertEquals(listOf("other"), first.entries.map { it.row.item.id })
        assertEquals(date, coordinator.session?.date)
        coordinator.geometry(20f, 600f, 0f, 144f)
        coordinator.move(50f)
        coordinator.geometry(20f, 500f, 0f, 144f)
        assertNull(coordinator.session)
        assertEquals(DropPlan.NoOp, coordinator.finish())
    }
    @Test fun `coordinator targets subtract inserted cards and maps a whole same time group to that minute`() {
        val earlier = row(60).let { it.copy(item = it.item.copy(id = "earlier")) }
        val middle = row(120).let { it.copy(item = it.item.copy(id = "middle")) }
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f, listOf(earlier, middle))
        val layout = coordinator.freezeLayout(emptyList(), 144f, 56f, 8f, 1f)
        coordinator.geometry(0f, 600f, layout.yAtMinute(120) - 200f, 144f)
        coordinator.move(100f)
        assertEquals(24, coordinator.session?.targetSlot)
        coordinator.move(140f) // Still within the existing 120-minute card band.
        assertEquals(24, coordinator.session?.targetSlot)
        coordinator.move(176f) // Past the card, in the next five-minute blank interval.
        assertEquals(25, coordinator.session?.targetSlot)
        assertEquals(125, (coordinator.finish() as DropPlan.Place).minute)
    }
    @Test fun `left and right viewport exits never commit even when vertical position is valid`() {
        for (outsideX in listOf(9f, 311f)) {
            val coordinator = AllDayDragCoordinator()
            coordinator.begin(row(), date, 100f, rootX = 150f)
            coordinator.geometry(20f, 600f, 0f, 144f, width = 300f, left = 10f)
            coordinator.pointer(150f, 200f)
            assertTrue(coordinator.session?.targetSlot != null)

            coordinator.pointer(outsideX, 200f)
            coordinator.geometry(20f, 600f, 10f, 144f, width = 300f, left = 10f)

            assertNull(coordinator.session?.targetSlot)
            assertEquals(DropPlan.NoOp, coordinator.finish())
            assertEquals(0f, coordinator.scrollVelocity, 0f)
        }
    }
    @Test fun `horizontal reentry recovers the target and viewport edges are valid`() {
        for (insideX in listOf(10f, 150f, 310f)) {
            val coordinator = AllDayDragCoordinator()
            coordinator.begin(row(), date, 100f, rootX = 150f)
            coordinator.geometry(20f, 600f, 0f, 144f, width = 300f, left = 10f)
            coordinator.pointer(-100f, 200f)
            assertNull(coordinator.session?.targetSlot)
            coordinator.pointer(insideX, 200f)
            assertEquals(75, (coordinator.finish() as DropPlan.Place).minute)
        }
    }
    @Test fun `density scales motion thresholds and speed together`() {
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f)
        coordinator.freezeLayout(emptyList(), 288f, 112f, 16f, 2f)
        coordinator.geometry(0f, 1200f, 0f, 288f)
        coordinator.move(7f)
        assertEquals(0f, coordinator.scrollStep(.016f, true, true), 0f)
        coordinator.move(8f)
        assertEquals(1000f, coordinator.scrollStep(.016f, true, true), 0f)
        coordinator.move(5f)
        assertEquals(1000f, coordinator.scrollStep(.016f, true, true), 0f)
        coordinator.move(-16f)
        assertTrue(coordinator.scrollStep(.05f, true, true) < 1000f)
        coordinator.cancel()
        assertEquals(0f, coordinator.scrollStep(.016f, true, true), 0f)
    }

    @Test fun `horizontal viewport movement cancels the captured coordinate system`() {
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f, rootX = 150f)
        coordinator.geometry(20f, 600f, 0f, 144f, width = 300f, left = 10f)
        coordinator.pointer(150f, 200f)
        coordinator.geometry(20f, 600f, 0f, 144f, width = 300f, left = 20f)
        assertNull(coordinator.session)
        assertEquals(DropPlan.NoOp, coordinator.finish())
    }

    @Test fun `density threshold applies even before first overlay layout`() {
        val coordinator = AllDayDragCoordinator()
        coordinator.begin(row(), date, 100f, density = 2f)
        coordinator.move(7f)
        coordinator.freezeLayout(emptyList(), 288f, 112f, 16f, 2f)
        coordinator.geometry(0f, 1200f, 0f, 288f)
        assertEquals(false, coordinator.session?.moved)
        assertEquals(DropPlan.NoOp, coordinator.finish())
    }
}
