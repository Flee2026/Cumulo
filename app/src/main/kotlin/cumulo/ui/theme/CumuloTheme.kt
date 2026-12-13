package cumulo.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import cumulo.core.theme.ColorMath

val LocalAppPalette = staticCompositionLocalOf<AppPalette> { error("CumuloTheme is required") }
internal val LocalIsDarkTheme = staticCompositionLocalOf { true }

/** All Material slots are explicit so default purple cannot leak into controls. */
internal fun AppPalette.materialScheme(): ColorScheme {
    val onCard = on(card)
    val onCanvas = on(surface)
    val light = !darkTheme
    // A custom middle grey can sit exactly at the text contrast boundary. Keep all
    // Material surfaces on its readable side before deriving their shared on-colors.
    fun readableSurface(color: Int) = if (ColorMath.contrastRatio(onCard, color) >= 4.5) color else card
    fun raised(fraction: Float) = readableSurface(blendColor(card, onCard, fraction))
    val variant = raised(0.04f)
    val bright = raised(0.10f)
    val dim = readableSurface(blendColor(card, surface, 0.6f))
    val lowest = readableSurface(surface)
    val high = raised(0.03f)
    val highest = raised(0.07f)
    val materialSurfaces = intArrayOf(card, variant, bright, dim, lowest, high, highest)
    fun readableOnSurfaces(preferred: Int, minimum: Double = 4.5): Int {
        for (step in 0..10) {
            val candidate = blendColor(preferred, onCard, step / 10f)
            if (materialSurfaces.all { ColorMath.contrastRatio(candidate, it) >= minimum }) return candidate
        }
        return onCard
    }
    fun container(color: Int) = blendColor(card, color, if (light) 0.14f else 0.18f)
    val accent = readableOnSurfaces(primary)
    val surfaceText = if (light) accent else onCard
    val secondarySurfaceText = if (light) {
        readableOnSurfaces(blendColor(accent, card, 0.28f))
    } else {
        readableOnSurfaces(blendColor(onCard, card, 0.30f))
    }
    val primaryContainer = container(primary)
    val tertiary = readableOnSurfaces(semantic.success)
    val tertiaryContainer = container(semantic.success)
    val error = readableOnSurfaces(semantic.danger)
    val errorContainer = container(semantic.danger)
    val inverseSurface = onCard
    val base = if (light) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = Color(accent),
        onPrimary = Color(on(accent)),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(on(primaryContainer)),
        inversePrimary = Color(ensureContrast(primary, inverseSurface)),
        secondary = Color(accent),
        onSecondary = Color(on(accent)),
        secondaryContainer = Color(selectionColor),
        onSecondaryContainer = Color(onSelection),
        tertiary = Color(tertiary),
        onTertiary = Color(on(tertiary)),
        tertiaryContainer = Color(tertiaryContainer),
        onTertiaryContainer = Color(on(tertiaryContainer)),
        background = Color(surface),
        onBackground = Color(if (light) accent else onCanvas),
        surface = Color(card),
        onSurface = Color(surfaceText),
        surfaceVariant = Color(variant),
        onSurfaceVariant = Color(secondarySurfaceText),
        surfaceTint = Color.Transparent,
        inverseSurface = Color(inverseSurface),
        inverseOnSurface = Color(on(inverseSurface)),
        error = Color(error),
        onError = Color(on(error)),
        errorContainer = Color(errorContainer),
        onErrorContainer = Color(on(errorContainer)),
        outline = Color(readableOnSurfaces(blendColor(if (light) accent else onCard, card, 0.55f), 3.0)),
        outlineVariant = Color(readableOnSurfaces(blendColor(if (light) accent else onCard, card, 0.72f), 3.0)),
        scrim = Color(semantic.scrim),
        surfaceBright = Color(bright),
        surfaceDim = Color(dim),
        surfaceContainerLowest = Color(lowest),
        surfaceContainerLow = Color(card),
        surfaceContainer = Color(card),
        surfaceContainerHigh = Color(high),
        surfaceContainerHighest = Color(highest),
    )
}

@Composable
fun CumuloTheme(palette: AppPalette, darkTheme: Boolean, content: @Composable () -> Unit) {
    val scheme = remember(palette) { palette.materialScheme() }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? Activity)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = isLightColor(palette.chrome)
                    isAppearanceLightNavigationBars = isLightColor(palette.chrome)
                }
                window.isNavigationBarContrastEnforced = false
            }
        }
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = cumuloTypography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(Radius.SM),
            small = RoundedCornerShape(Radius.BUTTON),
            medium = RoundedCornerShape(Radius.MD),
            large = RoundedCornerShape(Radius.LG),
            extraLarge = RoundedCornerShape(Radius.LG),
        ),
    ) {
        val viewport = remember { cumulo.ui.components.DialogViewport() }
        CompositionLocalProvider(
            LocalAppPalette provides palette,
            LocalIsDarkTheme provides darkTheme,
            cumulo.ui.components.LocalDialogViewport provides viewport,
            content = content,
        )
    }
}

private val cumuloTypography: Typography = run {
    fun style(size: TextUnit, line: TextUnit, medium: Boolean = false) = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = if (medium) FontWeight.Medium else FontWeight.Normal,
        fontSize = size,
        lineHeight = line,
    )
    Typography(
        displayLarge = style(TypeScale.HEADLINE, 36.sp),
        displayMedium = style(TypeScale.HEADLINE, 36.sp),
        displaySmall = style(TypeScale.HEADLINE, 36.sp),
        headlineLarge = style(TypeScale.HEADLINE, 36.sp),
        headlineMedium = style(TypeScale.TITLE, 30.sp, true),
        headlineSmall = style(TypeScale.TITLE, 30.sp, true),
        titleLarge = style(TypeScale.TITLE, 30.sp, true),
        titleMedium = style(TypeScale.SECTION, 24.sp, true),
        titleSmall = style(TypeScale.BODY, TypeScale.BODY_LINE_HEIGHT, true),
        bodyLarge = style(TypeScale.BODY, TypeScale.BODY_LINE_HEIGHT),
        bodyMedium = style(TypeScale.BODY, TypeScale.BODY_LINE_HEIGHT),
        bodySmall = style(TypeScale.CAPTION, TypeScale.CAPTION_LINE_HEIGHT),
        labelLarge = style(TypeScale.BODY, TypeScale.BODY_LINE_HEIGHT, true),
        labelMedium = style(TypeScale.CAPTION, TypeScale.CAPTION_LINE_HEIGHT, true),
        labelSmall = style(TypeScale.CAPTION, TypeScale.CAPTION_LINE_HEIGHT),
    )
}
