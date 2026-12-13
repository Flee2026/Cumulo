package cumulo.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulo.core.theme.ColorMath

/** Fixed semantic colors are resolved from resources with the editable palette. */
object Chrome {
    val STATUS_DONE: Int @Composable @ReadOnlyComposable get() = LocalAppPalette.current.semantic.success
    val STATUS_PENDING: Int @Composable @ReadOnlyComposable get() = LocalAppPalette.current.semantic.pending
}

object Space {
    val XS = 4.dp
    val S = 8.dp
    val M = 12.dp
    val L = 16.dp
    val XL = 24.dp
}

object Radius {
    val NONE = 0.dp
    val BUTTON = 6.dp
    val SM = 8.dp
    val MD = 14.dp
    val LG = 20.dp
}

object TypeScale {
    val CAPTION = 12.sp
    val BODY_SM = 13.sp
    val BODY = 15.sp
    val SECTION = 16.sp
    val TITLE = 20.sp
    val HEADLINE = 28.sp
    val CALENDAR_LABEL = 10.sp
    val BODY_LINE_HEIGHT = 22.sp
    val CAPTION_LINE_HEIGHT = 18.sp
}

object BorderWidth {
    val THIN = 1.dp
    val SELECTED = 2.dp
}

fun isLightColor(color: Int): Boolean = ColorMath.isLight(color)
fun blendColor(base: Int, overlay: Int, fraction: Float): Int = ColorMath.blend(base, overlay, fraction)
fun ensureContrast(foreground: Int, background: Int, minContrast: Double = 4.5): Int =
    ColorMath.ensureContrast(foreground, background, minContrast)

/** Cards and drag positioning share this font-aware height. */
@Composable
fun taskRowHeight(): Dp = maxOf(
    Size.BUBBLE_HEIGHT,
    textLineHeight(TypeScale.BODY, TypeScale.BODY_LINE_HEIGHT) +
        textLineHeight(TypeScale.CAPTION, TypeScale.CAPTION_LINE_HEIGHT) + Space.L,
)

/** Compose scales line height in proportion to the font under nonlinear font scaling. */
@Composable
fun textLineHeight(fontSize: TextUnit, lineHeight: TextUnit): Dp = with(LocalDensity.current) {
    kotlin.math.ceil((fontSize.toPx() * lineHeight.value / fontSize.value).toDouble()).toFloat().toDp()
}

object Size {
    val CONTENT_MAX = 840.dp
    val SUBTASK_TWO_COLUMN_MIN = 584.dp
    val TOUCH_TARGET_MIN = 48.dp
    val CALENDAR_HEADER = 48.dp
    val BUBBLE_HEIGHT = 64.dp
    val HOUR_MARKER_HEIGHT = 28.dp
    val SCROLL_BOTTOM_GAP = 120.dp
    val STATUS_ICON = 28.dp
    val SWIPE_ACTION = 56.dp
    val PLAN_CELL_MIN = 96.dp
    val PLAN_ROW_MIN = 36.dp
    val PLAN_TEXT_MIN_HEIGHT = 180.dp
    val EMPTY_HINT = 120.dp
    val CALENDAR_RING = 2.dp
    val STAR_SIZE = 48.dp
    val STAR_ICON = 32.dp
    val ICON_MD = 24.dp
}
