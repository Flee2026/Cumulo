package cumulo.core.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColorMathTest {

    @Test
    fun `黑白对比度是 21`() {
        assertEquals(21.0, ColorMath.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
    }

    @Test
    fun `同色对比度是 1`() {
        assertEquals(1.0, ColorMath.contrastRatio(0xFF123456.toInt(), 0xFF123456.toInt()), 0.001)
    }

    @Test
    fun `亮背景选深色文字`() {
        assertTrue(ColorMath.isLight(0xFFFFFFFF.toInt()))
        assertEquals(0xFF000000.toInt(), ColorMath.contrastOn(0xFFFFFFFF.toInt()))
    }

    @Test
    fun `暗背景选浅色文字`() {
        assertFalse(ColorMath.isLight(0xFF08080A.toInt()))
        assertEquals(0xFFFFFFFF.toInt(), ColorMath.contrastOn(0xFF08080A.toInt()))
    }

    @Test
    fun `低对比前景会被推到可读`() {
        val bg = 0xFFF4F5F7.toInt()
        val weak = 0xFFE0E0E0.toInt()
        val fixed = ColorMath.ensureContrast(weak, bg)
        assertTrue(ColorMath.contrastRatio(fixed, bg) >= 4.5)
    }

    @Test
    fun `已达标前景保持原样`() {
        val fg = 0xFF101214.toInt()
        val bg = 0xFFFFFFFF.toInt()
        assertEquals(fg, ColorMath.ensureContrast(fg, bg))
    }
}
