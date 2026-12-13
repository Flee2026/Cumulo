package cumulo.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgbColorInputStateTest {
    private val initial = 0xFF102030.toInt()

    @Test fun `partial and invalid RGB input survives unrelated recomposition without changing color`() {
        for (text in listOf("", "12, ", "12, 34, ", "12, 34, 256", "12, nope, 56")) {
            val input = RgbColorInputState(initial).edit(text)
            assertNull(parseColorInput(input.text))
            assertEquals(text, input.reconcile(initial).text)
        }
    }

    @Test fun `valid input keeps formatting through its own model echo and normalizes on blur`() {
        val typed = "12 34 56"
        val color = requireNotNull(parseColorInput(typed))
        val input = RgbColorInputState(initial).edit(typed)
        assertEquals(typed, input.reconcile(color).text)
        assertEquals("12, 34, 56", RgbColorInputState(color).text)
    }

    @Test fun `slider or applied theme replaces both valid and incomplete input while focused`() {
        val external = 0xFFABCDEF.toInt()
        for (text in listOf("12 34 56", "12, 34, ")) {
            val input = RgbColorInputState(initial).edit(text).reconcile(external)
            assertEquals("171, 205, 239", input.text)
            val edited = input.edit("171, 205, 240")
            assertEquals("171, 205, 240", edited.reconcile(0xFFABCDF0.toInt()).text)
        }
    }
}
