package cumulo.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cumulo.ui.theme.Space

/** Activity-window coordinates, shared with dialogs that use a separate window. */
internal class DialogViewport {
    var bottomPx by mutableFloatStateOf(Float.NaN)
}

internal val LocalDialogViewport = staticCompositionLocalOf { DialogViewport() }

/** Constrains the whole dialog rectangle, including its position, above the app bar / IME. */
@Composable
internal fun BoundedDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val viewport = LocalDialogViewport.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val density = LocalDensity.current
        val status = WindowInsets.statusBars.getTop(density)
        val ime = WindowInsets.ime.getBottom(density)
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val fullHeight = constraints.maxHeight.toFloat()
            val appBottom = viewport.bottomPx.takeIf { it.isFinite() } ?: fullHeight
            val bottom = minOf(appBottom, fullHeight - ime).coerceAtLeast(status.toFloat())
            val topPadding = with(density) { status.toDp() } + Space.S
            val bottomPadding = with(density) { (fullHeight - bottom).coerceAtLeast(0f).toDp() } + Space.S
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxSize().padding(start = Space.L, end = Space.L, top = topPadding, bottom = bottomPadding),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.layout.Box(Modifier.widthIn(max = 560.dp)) { content() }
            }
        }
    }
}
