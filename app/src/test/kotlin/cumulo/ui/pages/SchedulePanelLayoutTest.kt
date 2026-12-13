package cumulo.ui.pages

import org.junit.Assert.assertEquals
import org.junit.Test

class SchedulePanelLayoutTest {
    @Test fun `task panel bottom stays at viewport while calendar is revealed`() {
        val viewport = 800f
        val expandedCalendarTop = 280f
        val collapsedCalendarTop = 0f

        assertEquals(520f, schedulePanelHeightPx(viewport, expandedCalendarTop), 0f)
        assertEquals(800f, schedulePanelHeightPx(viewport, collapsedCalendarTop), 0f)
    }

    @Test fun `panel height never becomes negative when calendar fills viewport`() {
        assertEquals(0f, schedulePanelHeightPx(400f, 520f), 0f)
    }
}
