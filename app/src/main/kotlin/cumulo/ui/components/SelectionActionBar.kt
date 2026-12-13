package cumulo.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.cumulo.mobile.R
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

data class SelectionAction(
    val icon: Int,
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val semanticTone: SelectionSemanticTone? = null,
)

enum class SelectionSemanticTone { SUCCESS, DANGER }

/** Keeps one action lane until the available width requires a second icon row. */
@Composable
fun SelectionActionBar(
    count: Int,
    onInvert: () -> Unit,
    actions: List<SelectionAction>,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    val palette = LocalAppPalette.current
    val foreground = Color.White
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Surface(modifier = modifier.fillMaxWidth(), color = Color(palette.selectionColor), contentColor = foreground) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val singleRowMinWidth = 190.dp * fontScale +
                (Size.TOUCH_TARGET_MIN + Space.XS) * actions.size.toFloat()
            if (maxWidth < singleRowMinWidth) {
                Column(Modifier.fillMaxWidth()) {
                    SelectionControls(count, onInvert, foreground, Modifier.fillMaxWidth())
                    ActionIcons(actions, palette.semantic.success, palette.semantic.danger, foreground, Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    SelectionControls(count, onInvert, foreground, Modifier.weight(1f))
                    ActionIcons(actions, palette.semantic.success, palette.semantic.danger, foreground)
                }
            }
        }
    }
}

@Composable
private fun SelectionControls(
    count: Int,
    onInvert: () -> Unit,
    foreground: Color,
    modifier: Modifier,
) {
    Row(modifier = modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(
            text = "已选 $count",
            fontSize = TypeScale.CAPTION,
            color = foreground,
            modifier = Modifier.weight(1f).padding(start = Space.M),
            maxLines = 1,
        )
        SelectionIconControl(R.drawable.ic_invert, "反选", onInvert, foreground)
    }
}

@Composable
private fun ActionIcons(
    actions: List<SelectionAction>,
    success: Int,
    danger: Int,
    foreground: Color,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.XS, Alignment.End)) {
        actions.forEach { action ->
            val tint = when (action.semanticTone) {
                SelectionSemanticTone.SUCCESS -> Color(success)
                SelectionSemanticTone.DANGER -> Color(danger)
                null -> foreground
            }
            IconButton(
                onClick = action.onClick,
                enabled = action.enabled,
                modifier = Modifier.size(Size.TOUCH_TARGET_MIN),
            ) {
                Icon(
                    painter = painterResource(action.icon),
                    contentDescription = action.label,
                    tint = if (action.enabled) tint else foreground.copy(alpha = .38f),
                    modifier = Modifier.size(Size.ICON_MD),
                )
            }
        }
    }
}

@Composable
private fun SelectionIconControl(icon: Int, label: String, onClick: () -> Unit, foreground: Color) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(Size.TOUCH_TARGET_MIN),
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = foreground,
            modifier = Modifier.size(Size.ICON_MD))
    }
}
