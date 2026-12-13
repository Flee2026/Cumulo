package cumulo.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.ColorRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.cumulo.mobile.R
import cumulo.core.json.JArr
import cumulo.core.json.JNum
import cumulo.core.json.JObj
import cumulo.core.json.JStr
import cumulo.core.json.Json
import cumulo.core.theme.ColorMath
import java.util.UUID

data class SemanticColors(
    val text: Int,
    val ink: Int,
    val success: Int,
    val warning: Int,
    val danger: Int,
    val pending: Int,
    val holiday: Int,
    val festival: Int,
    val scrim: Int,
)

data class AppPalette(
    val primary: Int,
    val selection: Int,
    val surface: Int,
    val card: Int,
    val bubble: Int,
    val semantic: SemanticColors,
    val darkTheme: Boolean = false,
) {
    private val chromeBase = if (ColorMath.luminance(surface) < ColorMath.luminance(card)) surface else card
    val chrome: Int = blendColor(chromeBase, 0xFF000000.toInt(), if (isLightColor(chromeBase)) 0.12f else 0.32f)
    val onChrome: Int = on(chrome)
    val selectionColor: Int = selection
    val onSelection: Int = on(selectionColor)
    val selectionBorder: Int get() = selectionColor
    val selectionControlBorder: Int = if (darkTheme) sharedControlBorder(selectionColor, bubble, card, chrome) else selectionColor
    val calendarHoliday: Int get() = ensureContrast(semantic.holiday, card)
    val calendarFestival: Int get() = ensureContrast(semantic.festival, card)

    fun on(background: Int): Int = ColorMath.contrastOn(background)
}

enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), LIGHT("日间"), DARK("夜间") }

enum class AccentPreset(
    val label: String,
    @ColorRes internal val lightRes: Int,
    @ColorRes internal val darkRes: Int,
) {
    NEUTRAL("中性", R.color.accent_neutral_light, R.color.accent_neutral_dark),
    BLUE("蓝", R.color.accent_blue_light, R.color.accent_blue_dark),
    TEAL("青", R.color.accent_teal_light, R.color.accent_teal_dark),
    GREEN("绿", R.color.accent_green_light, R.color.accent_green_dark),
    AMBER("琥珀", R.color.accent_amber_light, R.color.accent_amber_dark),
    CORAL("珊瑚", R.color.accent_coral_light, R.color.accent_coral_dark),
    VIOLET("紫", R.color.accent_violet_light, R.color.accent_violet_dark),
}

data class PaletteColors(val primary: Int, val selection: Int, val surface: Int, val card: Int, val bubble: Int) {
    fun palette(semantic: SemanticColors, darkTheme: Boolean = false) =
        AppPalette(primary, selection, surface, card, bubble, semantic, darkTheme)

    fun displayed(darkTheme: Boolean): PaletteColors = if (darkTheme) {
        copy(card = bubble, bubble = card)
    } else {
        copy(primary = selection, selection = primary)
    }
    fun colorValue(category: PaletteCategory): Int = when (category) {
        PaletteCategory.PRIMARY -> primary
        PaletteCategory.SELECTION -> selection
        PaletteCategory.SURFACE -> surface
        PaletteCategory.CARD -> card
        PaletteCategory.BUBBLE -> bubble
    }
    fun withColor(category: PaletteCategory, color: Int): PaletteColors = when (category) {
        PaletteCategory.PRIMARY -> copy(primary = color)
        PaletteCategory.SELECTION -> copy(selection = color)
        PaletteCategory.SURFACE -> copy(surface = color)
        PaletteCategory.CARD -> copy(card = color)
        PaletteCategory.BUBBLE -> copy(bubble = color)
    }
}

data class ThemeSnapshot(val mode: ThemeMode, val accent: AccentPreset, val light: PaletteColors, val dark: PaletteColors)
data class SavedTheme(val id: String, val name: String, val snapshot: ThemeSnapshot)
data class ThemeState(
    val mode: ThemeMode,
    val accent: AccentPreset,
    val light: PaletteColors,
    val dark: PaletteColors,
    val savedThemes: List<SavedTheme> = emptyList(),
) {
    fun snapshot() = ThemeSnapshot(mode, accent, light, dark)
    fun isDark(systemDark: Boolean) = mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && systemDark)
}

enum class PaletteCategory(val label: String, val key: String) {
    PRIMARY("强调", "primary"),
    SELECTION("选中", "selection"),
    SURFACE("背景", "surface"),
    CARD("区块", "card"),
    BUBBLE("任务", "bubble"),
}

internal class ThemeDefaults(
    val light: PaletteColors,
    val dark: PaletteColors,
    val lightSemantic: SemanticColors,
    val darkSemantic: SemanticColors,
    val accents: Map<AccentPreset, Pair<Int, Int>>,
) {
    fun preset(accent: AccentPreset, isDark: Boolean): PaletteColors {
        val base = if (isDark) dark else light
        val seed = accents.getValue(accent).let { if (isDark) it.second else it.first }
        return PaletteColors(
            primary = seed,
            selection = blendColor(seed, if (isDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), if (isDark) .18f else .12f),
            surface = blendColor(base.surface, seed, if (isDark) .03f else .02f),
            card = blendColor(base.card, seed, .08f),
            bubble = blendColor(base.bubble, seed, if (isDark) .05f else .04f),
        )
    }

    fun state() = ThemeState(ThemeMode.SYSTEM, AccentPreset.NEUTRAL,
        preset(AccentPreset.NEUTRAL, false), preset(AccentPreset.NEUTRAL, true))

    companion object {
        fun from(context: Context): ThemeDefaults {
            fun c(@ColorRes id: Int) = context.getColor(id)
            fun semantic(dark: Boolean) = SemanticColors(
                c(R.color.text_light), c(R.color.text_dark),
                c(if (dark) R.color.success_dark else R.color.success_light),
                c(if (dark) R.color.warning_dark else R.color.warning_light),
                c(if (dark) R.color.danger_dark else R.color.danger_light),
                c(if (dark) R.color.pending_dark else R.color.pending_light),
                c(if (dark) R.color.holiday_dark else R.color.holiday_light),
                c(if (dark) R.color.festival_dark else R.color.festival_light),
                c(R.color.scrim),
            )
            return ThemeDefaults(
                PaletteColors(c(R.color.accent_neutral_light), c(R.color.accent_neutral_light),
                    c(R.color.light_background), c(R.color.light_card), c(R.color.light_task)),
                PaletteColors(c(R.color.accent_neutral_dark), c(R.color.accent_neutral_dark),
                    c(R.color.dark_background), c(R.color.dark_card), c(R.color.dark_task)),
                semantic(false), semantic(true),
                AccentPreset.entries.associateWith { c(it.lightRes) to c(it.darkRes) },
            )
        }
    }
}

class ThemeCustomization internal constructor(
    private val preferences: SharedPreferences,
    private val defaults: ThemeDefaults,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("cumulo_theme", Context.MODE_PRIVATE),
        ThemeDefaults.from(context.applicationContext),
    )

    var state by mutableStateOf(load())
        private set

    fun palette(systemDark: Boolean): AppPalette = if (state.isDark(systemDark)) {
        state.dark.displayed(true).palette(defaults.darkSemantic, darkTheme = true)
    } else {
        state.light.displayed(false).palette(defaults.lightSemantic)
    }

    fun colorsForDisplay(isDark: Boolean): PaletteColors =
        (if (isDark) state.dark else state.light).displayed(isDark)

    fun accentColor(preset: AccentPreset, isDark: Boolean): Int =
        defaults.preset(preset, isDark).displayed(isDark).primary

    fun setMode(mode: ThemeMode) = update(state.copy(mode = mode))

    fun applyAccent(accent: AccentPreset) {
        fun updateManaged(colors: PaletteColors, dark: Boolean): PaletteColors {
            val previous = defaults.preset(state.accent, dark)
            val next = defaults.preset(accent, dark)
            return PaletteCategory.entries.fold(colors) { result, role ->
                if (colors.colorValue(role) == previous.colorValue(role)) result.withColor(role, next.colorValue(role)) else result
            }
        }
        update(state.copy(accent = accent, light = updateManaged(state.light, false), dark = updateManaged(state.dark, true)))
    }

    fun setColor(category: PaletteCategory, color: Int, isDark: Boolean) {
        val opaque = color or 0xFF000000.toInt()
        val storedCategory = when {
            isDark && category == PaletteCategory.CARD -> PaletteCategory.BUBBLE
            isDark && category == PaletteCategory.BUBBLE -> PaletteCategory.CARD
            !isDark && category == PaletteCategory.PRIMARY -> PaletteCategory.SELECTION
            !isDark && category == PaletteCategory.SELECTION -> PaletteCategory.PRIMARY
            else -> category
        }
        update(if (isDark) state.copy(dark = state.dark.withColor(storedCategory, opaque))
            else state.copy(light = state.light.withColor(storedCategory, opaque)))
    }

    fun saveTheme(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 24 || state.savedThemes.any { it.name.equals(trimmed, true) }) return false
        update(state.copy(savedThemes = state.savedThemes + SavedTheme(UUID.randomUUID().toString(), trimmed, state.snapshot())))
        return true
    }

    fun overwriteTheme(id: String) = update(state.copy(savedThemes = state.savedThemes.map {
        if (it.id == id) it.copy(snapshot = state.snapshot()) else it
    }))

    fun applyTheme(id: String) {
        val snapshot = state.savedThemes.firstOrNull { it.id == id }?.snapshot ?: return
        update(ThemeState(snapshot.mode, snapshot.accent, snapshot.light, snapshot.dark, state.savedThemes))
    }

    fun deleteTheme(id: String) = update(state.copy(savedThemes = state.savedThemes.filterNot { it.id == id }))

    fun resetCurrent(isDark: Boolean) = update(if (isDark) state.copy(dark = defaults.preset(state.accent, true))
        else state.copy(light = defaults.preset(state.accent, false)))

    fun resetAll() = update(defaults.state())

    private fun update(next: ThemeState) {
        persist(next)
        state = next
    }

    private fun persist(next: ThemeState) {
        preferences.edit().putString(STATE_KEY, encodeThemeState(next)).apply()
    }

    private fun load(): ThemeState = preferences.getString(STATE_KEY, null)
        ?.let { runCatching { decodeThemeState(it) }.getOrNull() } ?: defaults.state()

    private companion object { const val STATE_KEY = "cumulo_theme_state" }
}

fun parseColorInput(input: String): Int? {
    val text = input.trim()
    val hex = text.removePrefix("#")
    if (hex.length == 6 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return hex.toIntOrNull(16)?.or(0xFF000000.toInt())
    }
    val channels = text.split(',', ' ', '，').filter { it.isNotBlank() }
    if (channels.size != 3) return null
    val rgb = channels.map { it.toIntOrNull()?.takeIf { value -> value in 0..255 } ?: return null }
    return (0xFF shl 24) or (rgb[0] shl 16) or (rgb[1] shl 8) or rgb[2]
}

fun colorToRgb(color: Int): String = "${(color ushr 16) and 255}, ${(color ushr 8) and 255}, ${color and 255}"
fun AppPalette.colorValue(category: PaletteCategory): Int = PaletteColors(primary, selection, surface, card, bubble).colorValue(category)

internal fun encodeThemeState(state: ThemeState): String {
    fun quote(text: String): String = buildString {
        append('"')
        text.forEach { c -> when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c.code < 32) append("\\u%04x".format(c.code)) else append(c)
        } }
        append('"')
    }
    fun colors(colors: PaletteColors) = PaletteCategory.entries.joinToString(",", "[", "]") { colors.colorValue(it).toString() }
    fun snapshot(s: ThemeSnapshot) = "{\"mode\":${quote(s.mode.name)},\"accent\":${quote(s.accent.name)},\"light\":${colors(s.light)},\"dark\":${colors(s.dark)}}"
    val saved = state.savedThemes.joinToString(",", "[", "]") {
        "{\"id\":${quote(it.id)},\"name\":${quote(it.name)},\"snapshot\":${snapshot(it.snapshot)}}"
    }
    return "{\"current\":${snapshot(state.snapshot())},\"saved\":$saved}"
}

internal fun decodeThemeState(text: String): ThemeState {
    fun JObj.string(key: String) = (map.getValue(key) as JStr).value
    fun colors(value: Any?): PaletteColors {
        val channels = (value as JArr).list.map { (it as JNum).exact.intValueExact() or 0xFF000000.toInt() }
        require(channels.size == PaletteCategory.entries.size)
        return PaletteColors(channels[0], channels[1], channels[2], channels[3], channels[4])
    }
    fun snapshot(value: Any?): ThemeSnapshot {
        val root = value as JObj
        return ThemeSnapshot(ThemeMode.valueOf(root.string("mode")), AccentPreset.valueOf(root.string("accent")),
            colors(root.map["light"]), colors(root.map["dark"]))
    }
    val root = Json.parse(text) as JObj
    val current = snapshot(root.map["current"])
    val saved = (root.map["saved"] as JArr).list.map {
        val entry = it as JObj
        SavedTheme(entry.string("id"), entry.string("name"), snapshot(entry.map["snapshot"]))
    }
    require(saved.map { it.id }.distinct().size == saved.size)
    return ThemeState(current.mode, current.accent, current.light, current.dark, saved)
}
