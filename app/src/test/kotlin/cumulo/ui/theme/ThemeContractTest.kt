package cumulo.ui.theme

import android.content.SharedPreferences
import androidx.compose.ui.graphics.toArgb
import java.io.File
import java.lang.reflect.Proxy
import javax.xml.parsers.DocumentBuilderFactory
import cumulo.core.theme.ColorMath
import org.junit.Assert.*
import org.junit.Test

class ThemeContractTest {
    private val colors: Map<String, Int> by lazy {
        val file = listOf(File("src/main/res/values/colors.xml"), File("app/src/main/res/values/colors.xml"))
            .first { it.exists() }
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            .getElementsByTagName("color")
        (0 until nodes.length).mapNotNull { index ->
            val node = nodes.item(index)
            parseColorInput(node.textContent)?.let { node.attributes.getNamedItem("name").nodeValue to it }
        }.toMap()
    }

    private val defaults by lazy {
        fun color(name: String) = colors.getValue(name)
        fun palette(dark: Boolean): PaletteColors {
            val mode = if (dark) "dark" else "light"
            return PaletteColors(color("accent_neutral_$mode"), color("accent_neutral_$mode"),
                color("${mode}_background"), color("${mode}_card"), color("${mode}_task"))
        }
        fun semantic(dark: Boolean): SemanticColors {
            val mode = if (dark) "dark" else "light"
            return SemanticColors(color("text_light"), color("text_dark"), color("success_$mode"),
                color("warning_$mode"), color("danger_$mode"), color("pending_$mode"),
                color("holiday_$mode"), color("festival_$mode"), color("scrim"))
        }
        ThemeDefaults(palette(false), palette(true), semantic(false), semantic(true),
            AccentPreset.entries.associateWith {
                color("accent_${it.name.lowercase()}_light") to color("accent_${it.name.lowercase()}_dark")
            })
    }

    @Test fun `presets provide distinct roles with low surface tint in both modes`() {
        val theme = ThemeCustomization(memoryPreferences(mutableMapOf()), defaults)
        for (accent in AccentPreset.entries) {
            theme.applyAccent(accent)
            for (dark in listOf(false, true)) {
                val actual = if (dark) theme.state.dark else theme.state.light
                val base = if (dark) defaults.dark else defaults.light
                val seed = defaults.preset(accent, dark).primary
                assertEquals(defaults.preset(accent, dark), actual)
                assertNotEquals(actual.primary, actual.selection)
                assertEquals(ColorMath.blend(base.surface, seed, if (dark) .03f else .02f), actual.surface)
                assertEquals(ColorMath.blend(base.card, seed, .08f), actual.card)
                assertEquals(ColorMath.blend(base.bubble, seed, if (dark) .05f else .04f), actual.bubble)
                assertNotEquals(actual.card, actual.bubble)
            }
        }
    }

    @Test fun `visible roles swap day emphasis with selection and night cards with tasks`() {
        val theme = ThemeCustomization(memoryPreferences(mutableMapOf()), defaults)
        val light = theme.colorsForDisplay(false)
        assertEquals(theme.state.light.selection, light.primary)
        assertEquals(theme.state.light.primary, light.selection)
        val dark = theme.colorsForDisplay(true)
        assertEquals(theme.state.dark.bubble, dark.card)
        assertEquals(theme.state.dark.card, dark.bubble)

        theme.setColor(PaletteCategory.PRIMARY, 0xFF2576C8.toInt(), isDark = false)
        assertEquals(0xFF2576C8.toInt(), theme.palette(false).primary)
        theme.setColor(PaletteCategory.CARD, 0xFF252525.toInt(), isDark = true)
        assertEquals(0xFF252525.toInt(), theme.palette(true).card)
    }

    @Test fun `delete and task calendar markers use vivid red while festivals use yellow`() {
        assertEquals(0xFFE60000.toInt(), colors.getValue("danger_light"))
        assertEquals(0xFFFF1744.toInt(), colors.getValue("danger_dark"))
        assertEquals(0xFF8A6500.toInt(), colors.getValue("festival_light"))
        assertEquals(0xFFFFD54F.toInt(), colors.getValue("festival_dark"))
    }

    @Test fun `preset switching retains each manual role and named snapshots`() {
        val prefs = memoryPreferences(mutableMapOf())
        val theme = ThemeCustomization(prefs, defaults)
        theme.applyAccent(AccentPreset.BLUE)
        theme.setColor(PaletteCategory.CARD, 0xFF123456.toInt(), false)
        theme.setColor(PaletteCategory.PRIMARY, 0xFFABCDEF.toInt(), true)
        assertTrue(theme.saveTheme("自定义"))
        val saved = theme.state.savedThemes.single()
        theme.applyAccent(AccentPreset.TEAL)
        assertEquals(0xFF123456.toInt(), theme.state.light.card)
        assertEquals(0xFFABCDEF.toInt(), theme.state.dark.primary)
        assertEquals(defaults.preset(AccentPreset.TEAL, false).surface, theme.state.light.surface)
        assertEquals(saved, theme.state.savedThemes.single())
        assertEquals(theme.state, ThemeCustomization(prefs, defaults).state)
        val dark = theme.state.dark
        theme.resetCurrent(false)
        assertEquals(defaults.preset(AccentPreset.TEAL, false), theme.state.light)
        assertEquals(dark, theme.state.dark)
        assertEquals(saved, theme.state.savedThemes.single())
        theme.applyTheme(saved.id)
        assertEquals(saved.snapshot, theme.state.snapshot())
        theme.overwriteTheme(saved.id)
        theme.deleteTheme(saved.id)
        assertTrue(theme.state.savedThemes.isEmpty())
    }

    @Test fun `custom fills stay exact with automatically contrasting text`() {
        val samples = (0..255).map { 0xFF000000.toInt() or (it * 0x010101) } +
            listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(),
                0xFFFFFF00.toInt(), 0xFF00FFFF.toInt(), 0xFFFF00FF.toInt())
        val theme = ThemeCustomization(memoryPreferences(mutableMapOf()), defaults)
        for (rgb in samples) {
            for (role in PaletteCategory.entries) theme.setColor(role, rgb, false)
            val palette = theme.palette(false)
            for (role in PaletteCategory.entries) assertEquals(rgb, palette.colorValue(role))
            assertEquals(rgb, palette.selectionColor)
            assertEquals(ColorMath.contrastOn(rgb), palette.onSelection)
            assertEquals(ColorMath.contrastOn(rgb), palette.on(rgb))
            assertTrue(ColorMath.contrastRatio(palette.on(rgb), rgb) >= 4.5)
            assertEquals(rgb, palette.controlBorderOn(rgb))
            val scheme = palette.materialScheme()
            assertEquals(scheme.primary.toArgb(), scheme.onSurface.toArgb())
            assertEquals(scheme.primary.toArgb(), scheme.onBackground.toArgb())
            assertEquals(rgb, scheme.surfaceContainer.toArgb())
            assertEquals(rgb, scheme.background.toArgb())
            assertEquals(rgb, scheme.secondaryContainer.toArgb())
            assertEquals(0, scheme.surfaceTint.toArgb())
            val pairs = listOf(scheme.onBackground to scheme.background, scheme.onSurface to scheme.surface,
                scheme.onSurfaceVariant to scheme.surfaceVariant, scheme.onPrimary to scheme.primary,
                scheme.onError to scheme.error)
            pairs.forEach { (fg, bg) -> assertTrue(ColorMath.contrastRatio(fg.toArgb(), bg.toArgb()) >= 4.5) }
            assertEquals(ColorMath.contrastOn(rgb), scheme.onSecondaryContainer.toArgb())
        }
    }

    @Test fun `daylight selected controls do not acquire contrasting black outlines`() {
        val palette = defaults.light.copy(selection = 0xFFE3BC6B.toInt(),
            card = 0xFF333333.toInt(), bubble = 0xFFFFFFFF.toInt()).palette(defaults.lightSemantic)
        assertEquals(palette.selection, palette.selectionColor)
        assertEquals(ColorMath.contrastOn(palette.selectionColor), palette.onSelection)
        for (bg in listOf(palette.card, palette.bubble, palette.chrome)) {
            assertEquals(palette.selectionColor, palette.controlBorderOn(bg))
        }
    }

    @Test fun `daylight bottom navigation uses exact selection and white inactive icons`() {
        val palette = defaults.light.copy(primary = 0xFF8EB8F6.toInt(), selection = 0xFFE3BC6B.toInt())
            .palette(defaults.lightSemantic)
        assertEquals(palette.selection, palette.bottomNavigationSelectedColor())
        assertEquals(0xFFFFFFFF.toInt(), palette.bottomNavigationUnselectedColor())
        assertNotEquals(ensureContrast(palette.primary, palette.chrome), palette.bottomNavigationSelectedColor())
    }

    @Test fun `night selected controls and navigation retain their existing contrast behavior`() {
        val palette = defaults.dark.copy(selection = 0xFFE3BC6B.toInt())
            .palette(defaults.darkSemantic, darkTheme = true)
        assertEquals(ColorMath.contrastOn(palette.selectionColor), palette.onSelection)
        assertEquals(ensureContrast(palette.primary, palette.chrome), palette.bottomNavigationSelectedColor())
        assertEquals(ensureContrast(blendColor(palette.chrome, palette.onChrome, .55f), palette.chrome, 3.0),
            palette.bottomNavigationUnselectedColor())
        for (bg in listOf(palette.card, palette.bubble, palette.chrome)) {
            assertTrue(ColorMath.contrastRatio(palette.controlBorderOn(bg), bg) >= 3.0)
        }
    }

    @Test fun `selection rendering follows actual theme mode rather than customized surface brightness`() {
        val theme = ThemeCustomization(memoryPreferences(mutableMapOf()), defaults)
        theme.setColor(PaletteCategory.CARD, 0xFF121212.toInt(), false)
        theme.setColor(PaletteCategory.SELECTION, 0xFFE3BC6B.toInt(), false)
        theme.setMode(ThemeMode.LIGHT)
        assertFalse(theme.palette(true).darkTheme)
        assertEquals(ColorMath.contrastOn(theme.palette(true).selectionColor), theme.palette(true).onSelection)
        theme.setMode(ThemeMode.DARK)
        val night = theme.palette(false)
        assertTrue(night.darkTheme)
        assertEquals(ColorMath.contrastOn(night.selectionColor), night.onSelection)
    }

    @Test fun `named save validation and storage round trip remain atomic`() {
        val writes = mutableListOf<Map<String, Any?>>()
        val prefs = memoryPreferences(mutableMapOf()) { writes += it }
        val theme = ThemeCustomization(prefs, defaults)
        assertTrue(theme.saveTheme("  Work  "))
        assertFalse(theme.saveTheme("work"))
        assertFalse(theme.saveTheme(" "))
        assertFalse(theme.saveTheme("x".repeat(25)))
        for (mode in ThemeMode.entries) {
            theme.setMode(mode)
            assertEquals(mode == ThemeMode.DARK || mode == ThemeMode.SYSTEM, theme.state.isDark(true))
            assertEquals(mode == ThemeMode.DARK, theme.state.isDark(false))
            assertEquals(theme.state, ThemeCustomization(prefs, defaults).state)
            assertEquals(theme.state, decodeThemeState(encodeThemeState(theme.state)))
        }
        assertTrue(writes.all { it.keys == setOf("cumulo_theme_state") })
    }

    private fun memoryPreferences(
        values: MutableMap<String, Any>,
        onApply: (Map<String, Any?>) -> Unit = {},
    ): SharedPreferences {
        val updates = mutableMapOf<String, Any?>()
        lateinit var editor: SharedPreferences.Editor
        editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
            when (method.name) {
                "putInt", "putString" -> { updates[args!![0] as String] = args[1]; editor }
                "apply" -> {
                    updates.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                    onApply(updates.toMap())
                    updates.clear()
                    null
                }
                else -> error("Unexpected editor method: ${method.name}")
            }
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getInt", "getString" -> values[args!![0]] ?: args[1]
                "contains" -> values.containsKey(args!![0])
                "edit" -> editor
                else -> error("Unexpected preference method: ${method.name}")
            }
        } as SharedPreferences
    }
}
