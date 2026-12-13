package cumulo.ui.pages

import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AllDayDragModelsTest {
    private fun row(id: String, minute: Int? = null, created: Long = 0L) = ItemRow(Item(
        id = id, kind = ItemKind.TASK, taskSubtype = TaskSubtype.TODO, title = id,
        dueMinute = minute, createdAt = created, updatedAt = created,
    ), emptyMap())

    @Test fun `empty day has full unchanged time scale and all five minute targets`() {
        val layout = AllDayTimeLayout(emptyList(), "drag", 144f, 56f, 8f)
        assertEquals(3456f, layout.height, 0f)
        assertTrue(layout.entries.isEmpty())
        for (slot in 0..287) {
            assertEquals(slot, layout.slotAt(slot * 12f))
            assertEquals(slot * 12f, layout.yAtMinute(slot * 5), 0.001f)
        }
        assertEquals(0, layout.slotAt(-100f))
        assertEquals(287, layout.slotAt(100_000f))
        assertNull(layout.slotAt(Float.NaN))
    }

    @Test fun `every card adds height while blank time keeps original scale`() {
        val layout = AllDayTimeLayout(listOf(row("a", 60), row("b", 180)), "drag", 144f, 56f, 8f)
        assertEquals(3456f + 128f, layout.height, 0f)
        assertEquals(144f, layout.entries[0].top, 0f)
        assertEquals(432f + 64f, layout.entries[1].top, 0f)
        assertEquals(288f, layout.entries[1].top - (layout.entries[0].top + 64f), 0f)
        assertEquals(288f + 64f, layout.yAtMinute(120), 0f)
        assertEquals(24, layout.slotAt(layout.yAtMinute(120)))
        assertEquals(60, layout.slotAt(layout.yAtMinute(300)))
    }

    @Test fun `same minute stack is visible nonoverlapping and reverses to one target`() {
        val layout = AllDayTimeLayout(listOf(row("c", 600, 3), row("a", 600, 1), row("b", 600, 2)),
            "drag", 144f, 56f, 8f)
        assertEquals(listOf("a", "b", "c"), layout.entries.map { it.row.item.id })
        for ((index, entry) in layout.entries.withIndex()) {
            assertEquals(1440f + index * 64f, entry.top, 0f)
            assertEquals(120, layout.slotAt(entry.top + entry.height / 2f))
        }
        assertEquals(121, layout.slotAt(layout.yAtMinute(605)))
        assertEquals(1440f + 128f, layout.insertionY(row("new", created = 2), 600), 0f)
    }

    @Test fun `source is excluded once and all other statuses remain in stable order`() {
        val dragged = row("drag", 600)
        val done = row("done", 480).let { it.copy(item = it.item.copy(status = ItemStatus.DONE)) }
        val layout = AllDayTimeLayout(listOf(row("later", 720), dragged, done, row("undated")),
            dragged.key, 144f, 56f, 8f)
        assertEquals(listOf("done", "later"), layout.entries.map { it.row.item.id })
        assertFalse(layout.entries.any { it.row.key == dragged.key })
        assertEquals(ItemStatus.DONE, layout.entries.first().row.displayStatus)
    }

    @Test fun `layout applies scaled actual card heights without changing time gaps`() {
        val layout = AllDayTimeLayout(listOf(row("first", 60), row("second", 120)), "drag", 144f, 112f, 8f)
        assertEquals(144f, layout.entries[1].top - layout.entries[0].top - 120f, 0f)
        assertEquals(24, layout.slotAt(layout.entries[1].top + 100f))
        assertEquals(36, layout.slotAt(layout.yAtMinute(180)))
    }

    @Test fun `non grid card bands map to nearest five minute time without shifting later time`() {
        val layout = AllDayTimeLayout(listOf(row("non grid", 603)), "drag", 144f, 56f, 8f)
        val entry = layout.entries.single()
        assertEquals(121, layout.slotAt(entry.top + 20f))
        assertEquals(122, layout.slotAt(layout.yAtMinute(610)))
        assertEquals(287, layout.slotAt(layout.yAtMinute(1440)))
    }

    @Test fun `normal direction latches five hundred dp per second when the finger stops`() {
        val scroll = DragScrollController()
        assertEquals(0f, scroll.step(0.016f, 300f, 600f), 0f)
        scroll.pointerDelta(10f)
        repeat(100) { assertEquals(500f, scroll.step(0.016f, 300f, 600f), 0f) }
        scroll.pointerDelta(0f)
        assertEquals(500f, scroll.step(0.016f, 300f, 600f), 0f)
    }

    @Test fun `edge acceleration starts before the boundary and overshoot remains capped`() {
        val down = DragScrollController().also { it.pointerDelta(10f) }
        assertEquals(500f, down.step(0.016f, 504f, 600f), 0f)
        assertEquals(750f, down.step(0.016f, 552f, 600f), 0.001f)
        assertEquals(1000f, down.step(0.016f, 600f, 600f), 0f)
        assertEquals(1000f, down.step(0.016f, 1000f, 600f), 0f)
        val up = DragScrollController().also { it.pointerDelta(-10f) }
        assertEquals(-1000f, up.step(0.016f, -100f, 600f), 0f)
        assertEquals(-500f, up.step(0.016f, 96f, 600f), 0f)
    }

    @Test fun `opposite motion at the same edge brakes crosses zero and turns in 150 milliseconds`() {
        val scroll = DragScrollController().also { it.pointerDelta(10f) }
        assertEquals(1000f, scroll.step(0.016f, 600f, 600f), 0f)
        scroll.pointerDelta(-12f)
        val braking = scroll.step(0.05f, 600f, 600f)
        val nearZero = scroll.step(0.05f, 600f, 600f)
        assertTrue(braking in 0f..1000f)
        assertTrue(nearZero in 0f..braking)
        assertEquals(-500f, scroll.step(0.05f, 600f, 600f), 0.001f)
        repeat(20) { assertEquals(-500f, scroll.step(0.016f, 600f, 600f), 0f) }
    }

    @Test fun `tiny pointer jitter does not reverse the latched direction`() {
        val scroll = DragScrollController().also { it.pointerDelta(10f) }
        scroll.step(0.016f, 300f, 600f)
        repeat(10) { scroll.pointerDelta(-0.5f); scroll.pointerDelta(0.5f) }
        assertEquals(1, scroll.direction)
        assertEquals(500f, scroll.step(0.016f, 300f, 600f), 0f)
    }

    @Test fun `initial intent needs four dp and reverse needs twelve from the farthest position`() {
        val scroll = DragScrollController()
        scroll.pointerDelta(3.9f)
        assertEquals(0, scroll.direction)
        scroll.pointerDelta(.2f)
        assertEquals(1, scroll.direction)
        scroll.pointerDelta(50f)
        scroll.pointerDelta(-8f)
        scroll.pointerDelta(3f)
        scroll.pointerDelta(-6.9f)
        assertEquals(1, scroll.direction)
        scroll.pointerDelta(-.2f)
        assertEquals(-1, scroll.direction)
        scroll.pointerDelta(-30f)
        scroll.pointerDelta(11.9f)
        assertEquals(-1, scroll.direction)
        scroll.pointerDelta(.2f)
        assertEquals(1, scroll.direction)
    }

    @Test fun `edge speed is monotonic bounded and symmetric inside and outside the viewport`() {
        val down = DragScrollController().also { it.pointerDelta(4f) }
        val speeds = listOf(504f, 510f, 520f, 552f, 599f, 600f, 650f, 1000f)
            .map { down.step(.016f, it, 600f) }
        assertEquals(500f, speeds.first(), 0f)
        assertEquals(1000f, speeds.last(), 0f)
        assertTrue(speeds.zipWithNext().all { (a, b) -> a <= b })
        assertTrue(speeds.all { it in 500f..1000f })
        val up = DragScrollController().also { it.pointerDelta(-4f) }
        assertEquals(-1000f, up.step(.016f, -1000f, 600f), 0f)
        assertEquals(-500f, up.step(.016f, 300f, 600f), 0f)
    }

    @Test fun `normal region uses five hundred baseline and ramps to one thousand`() {
        val scroll = DragScrollController().also { it.pointerDelta(10f) }
        assertEquals(500f, scroll.step(.016f, 300f, 600f), 0f)
        assertEquals(750f, scroll.step(.016f, 552f, 600f), 0.001f)
        assertEquals(1000f, scroll.step(.016f, 600f, 600f), 0f)
    }

    @Test fun `bottom edge uses the clipped height when the schedule card continues offscreen`() {
        val visibleHeight = visibleDragViewportHeight(700f, 300f, 720f)
        val scroll = DragScrollController().also { it.pointerDelta(10f) }
        assertEquals(1000f, scroll.step(.016f, visibleHeight, visibleHeight), 0f)
        val fullCardHeight = DragScrollController().also { it.pointerDelta(10f) }
        assertEquals(500f, fullCardHeight.step(.016f, visibleHeight, 700f), 0f)
    }

    @Test fun `left half disables auto scrolling immediately but keeps drag direction`() {
        val scroll = DragScrollController().also { it.pointerDelta(10f) }
        assertEquals(500f, scroll.step(.016f, 300f, 600f, pointerX = 300f, viewportWidth = 400f), 0f)
        assertEquals(0f, scroll.step(.016f, 300f, 600f, pointerX = 199f, viewportWidth = 400f), 0f)
        assertEquals(1, scroll.direction)
        assertEquals(0f, scroll.velocity, 0f)
        assertEquals(500f, scroll.step(.016f, 300f, 600f, pointerX = 201f, viewportWidth = 400f), 0f)
    }

    @Test fun `feedback distinguishes manual auto and edge zones symmetrically`() {
        assertEquals(DragScrollFeedback.MANUAL,
            dragScrollFeedback(100f, 0f, 400f, 300f, 600f, 1))
        assertEquals(DragScrollFeedback.MANUAL,
            dragScrollFeedback(300f, 0f, 400f, 300f, 600f, 0))
        assertEquals(DragScrollFeedback.AUTO,
            dragScrollFeedback(300f, 0f, 400f, 300f, 600f, 1))
        assertEquals(DragScrollFeedback.EDGE,
            dragScrollFeedback(300f, 0f, 400f, 550f, 600f, 1))
        assertEquals(DragScrollFeedback.AUTO,
            dragScrollFeedback(300f, 0f, 400f, 550f, 600f, -1))
        assertEquals(DragScrollFeedback.EDGE,
            dragScrollFeedback(300f, 0f, 400f, 50f, 600f, -1))
    }

    @Test fun `scroll boundaries stop requests and the reverse direction remains available`() {
        val scroll = DragScrollController().also { it.pointerDelta(10f) }
        val requested = scroll.step(0.016f, 600f, 600f) * 0.016f
        scroll.consumed(requested, 1f)
        assertEquals(0f, scroll.velocity, 0f)
        repeat(10) { assertEquals(0f, scroll.step(0.016f, 600f, 600f, true, false), 0f) }
        scroll.pointerDelta(-12f)
        assertEquals(-500f, scroll.step(0.016f, 600f, 600f, true, false), 0f)
    }

    @Test fun `stop clears velocity direction and reversal state synchronously`() {
        val scroll = DragScrollController().also { it.pointerDelta(10f) }
        scroll.step(0.016f, 300f, 600f)
        scroll.pointerDelta(-12f)
        scroll.step(0.03f, 300f, 600f)
        scroll.stop()
        assertEquals(0, scroll.direction)
        assertEquals(0f, scroll.velocity, 0f)
        repeat(20) { assertEquals(0f, scroll.step(0.016f, 300f, 600f), 0f) }
    }
}
