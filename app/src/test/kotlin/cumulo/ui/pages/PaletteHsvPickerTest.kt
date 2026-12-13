package cumulo.ui.pages

import cumulo.ui.theme.RgbColorInputState
import cumulo.ui.theme.colorToRgb
import cumulo.ui.theme.ensureContrast
import cumulo.ui.theme.parseColorInput
import cumulo.core.theme.ColorMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteHsvPickerTest {
    @Test fun `hue ring maps top right bottom and left to hue wheel directions`() {
        assertEquals(0f, hueAtPoint(50f, 0f, 50f, 50f), .001f)
        assertEquals(90f, hueAtPoint(100f, 50f, 50f, 50f), .001f)
        assertEquals(180f, hueAtPoint(50f, 100f, 50f, 50f), .001f)
        assertEquals(270f, hueAtPoint(0f, 50f, 50f, 50f), .001f)
    }

    @Test fun `saturation value square maps its corners and center`() {
        assertEquals(HsvColor(210f, 0f, 1f), saturationValueAtPoint(10f, 20f, 10f, 20f, 100f, 210f))
        assertEquals(HsvColor(210f, 1f, 0f), saturationValueAtPoint(110f, 120f, 10f, 20f, 100f, 210f))
        assertEquals(HsvColor(210f, .5f, .5f), saturationValueAtPoint(60f, 70f, 10f, 20f, 100f, 210f))
    }

    @Test fun `picker hit testing separates inner square hue ring gap and outside`() {
        assertEquals(HsvPickerTarget.SATURATION_VALUE, hsvPickerTargetAt(100f, 100f, 200f, 200f))
        assertEquals(HsvPickerTarget.HUE, hsvPickerTargetAt(100f, 8.5f, 200f, 200f))
        assertNull(hsvPickerTargetAt(100f, 35f, 200f, 200f))
        assertNull(hsvPickerTargetAt(-1f, 100f, 200f, 200f))
    }

    @Test fun `saturation square corners are tangent to the hue ring inner edge`() {
        val geometry = hsvPickerGeometry(256f)
        assertEquals(geometry.innerRingRadius, geometry.squareCornerRadius, .001f)
        assertTrue(geometry.squareSize < 256f * .62f)
        assertEquals(HsvPickerTarget.SATURATION_VALUE,
            hsvPickerTargetAt(128f + geometry.squareSize / 2f, 128f + geometry.squareSize / 2f, 256f, 256f))
    }

    @Test fun `green festival role remains readable on light and dark cards`() {
        val lightGreen = 0xFF2F6B47.toInt()
        val darkGreen = 0xFF8ED1A4.toInt()
        val lightCard = 0xFFBDBDBD.toInt()
        val darkCard = 0xFF1B1B1B.toInt()
        assertTrue(ColorMath.contrastRatio(ensureContrast(lightGreen, lightCard), lightCard) >= 4.5)
        assertTrue(ColorMath.contrastRatio(ensureContrast(darkGreen, darkCard), darkCard) >= 4.5)
    }

    @Test fun `hue updates preserve saturation and value while square updates preserve hue`() {
        val initial = HsvColor(30f, .7f, .8f)
        val hueUpdated = updateHsvAtPoint(HsvPickerTarget.HUE, 100f, 8.5f, 200f, 200f, initial)
        assertEquals(0f, hueUpdated.hue, .001f)
        assertEquals(initial.saturation, hueUpdated.saturation, .001f)
        assertEquals(initial.value, hueUpdated.value, .001f)

        val squareUpdated = updateHsvAtPoint(HsvPickerTarget.SATURATION_VALUE, 162f, 38f, 200f, 200f, initial)
        assertEquals(initial.hue, squareUpdated.hue, .001f)
        assertEquals(1f, squareUpdated.saturation, .001f)
        assertEquals(1f, squareUpdated.value, .001f)
    }

    @Test fun `hsv conversion handles primaries grayscale and wrapped hue`() {
        assertEquals(0xFFFF0000.toInt(), hsvToColor(HsvColor(0f, 1f, 1f)))
        assertEquals(0xFF00FF00.toInt(), hsvToColor(HsvColor(120f, 1f, 1f)))
        assertEquals(0xFF0000FF.toInt(), hsvToColor(HsvColor(240f, 1f, 1f)))
        assertEquals(0xFF808080.toInt(), hsvToColor(HsvColor(330f, 0f, 128f / 255f)))
        assertEquals(hsvToColor(HsvColor(0f, 1f, 1f)), hsvToColor(HsvColor(360f, 1f, 1f)))
    }

    @Test fun `RGB input stays synchronized with picker color conversions`() {
        val initial = 0xFF12A3F0.toInt()
        val edited = 0xFF35D980.toInt()
        val input = RgbColorInputState(initial).edit("53, 217, 128")
        val pickerColor = hsvToColor(rgbToHsv(parseColorInput(input.text)!!))
        assertColorClose(edited, pickerColor)
        assertEquals(input, input.reconcile(edited))

        val partialInput = RgbColorInputState(initial).edit("53,")
        val changedExternally = 0xFFFF0000.toInt()
        assertEquals(colorToRgb(changedExternally), partialInput.reconcile(changedExternally).text)
    }

    @Test fun `rgb hsv round trip preserves palette color channels`() {
        listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF12A3F0.toInt(), 0xFF35D980.toInt())
            .forEach { color -> assertColorClose(color, hsvToColor(rgbToHsv(color))) }
    }

    private fun assertColorClose(expected: Int, actual: Int) {
        assertEquals(expected ushr 24 and 0xFF, actual ushr 24 and 0xFF)
        assertTrue(kotlin.math.abs((expected ushr 16 and 0xFF) - (actual ushr 16 and 0xFF)) <= 1)
        assertTrue(kotlin.math.abs((expected ushr 8 and 0xFF) - (actual ushr 8 and 0xFF)) <= 1)
        assertTrue(kotlin.math.abs((expected and 0xFF) - (actual and 0xFF)) <= 1)
    }
}
