package cumulo.ui.pages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DimensionLayoutTest {
    @Test fun `dimension progress color switches at each quarter boundary`() {
        val red = 0xFFE53935.toInt()
        val yellow = 0xFFFFC107.toInt()
        val green = 0xFF43A047.toInt()
        val blue = 0xFF1E88E5.toInt()

        assertEquals(red, dimensionProgressColor(0))
        assertEquals(red, dimensionProgressColor(24))
        assertEquals(yellow, dimensionProgressColor(25))
        assertEquals(yellow, dimensionProgressColor(49))
        assertEquals(green, dimensionProgressColor(50))
        assertEquals(green, dimensionProgressColor(74))
        assertEquals(blue, dimensionProgressColor(75))
        assertEquals(blue, dimensionProgressColor(100))
        assertEquals(red, dimensionProgressColor(-10))
        assertEquals(blue, dimensionProgressColor(110))
    }

    @Test
    fun `normal size keeps compact fixed columns and gives remaining width to progress`() {
        val columns = dimensionColumns(300f, 1f, false)

        assertEquals(56f, columns.name, 0f)
        assertEquals(48f, columns.level, 0f)
        assertEquals(300f, columns.row, 0f)
        assertEquals(196f, columns.row - columns.name - columns.level, 0f)
    }

    @Test
    fun `narrow view at large font scrolls without collapsing progress or deletion target`() {
        val columns = dimensionColumns(256f, 2f, true)

        assertTrue(columns.row > 256f)
        assertEquals(112f, columns.name, 0f)
        assertEquals(96f, columns.level, 0f)
        assertTrue(columns.row - columns.name - columns.level - 48f >= 128f)
    }

    @Test
    fun `deletion mode preserves aligned text columns and small system text keeps baseline widths`() {
        val normal = dimensionColumns(800f, 0.9f, false)
        val trimming = dimensionColumns(800f, 0.9f, true)

        assertEquals(normal, trimming)
        assertEquals(56f, normal.name, 0f)
        assertEquals(48f, normal.level, 0f)
    }

    @Test
    fun `long dimension names expand the shared name column while retaining progress space`() {
        val columns = dimensionColumns(300f, 1f, false, requiredNameWidth = 132f)

        assertEquals(132f, columns.name, 0f)
        assertEquals(300f, columns.row, 0f)
        assertTrue(columns.row - columns.name - columns.level >= 64f)
    }

    @Test
    fun `long dimension names remain visible and the rest of the row scrolls horizontally`() {
        val columns = dimensionColumns(300f, 1f, true, requiredNameWidth = 240f)

        assertEquals(240f, columns.name, 0f)
        assertEquals(400f, columns.row, 0f)
    }
}
