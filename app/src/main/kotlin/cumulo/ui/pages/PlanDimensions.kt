package cumulo.ui.pages

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.cumulo.mobile.R
import cumulo.core.model.Dimension
import cumulo.core.rules.DimensionValue
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import cumulo.ui.theme.ensureContrast

internal data class DimensionColumns(val name: Float, val level: Float, val row: Float)

internal fun dimensionProgressColor(progress: Int): Int {
    val stops = intArrayOf(0xFFE53935.toInt(), 0xFFFFC107.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt())
    return stops[(progress.coerceIn(0, 100) / 25).coerceAtMost(stops.lastIndex)]
}

/** Preserve the Cumulo columns; scroll rather than crush progress at large text sizes. */
internal fun dimensionColumns(
    available: Float,
    fontScale: Float,
    trimming: Boolean,
    requiredNameWidth: Float? = null,
): DimensionColumns {
    val scale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val minimumName = 56f * scale
    val name = requiredNameWidth?.takeIf { it.isFinite() }
        ?.coerceAtLeast(minimumName) ?: minimumName
    val level = 48f * scale
    val progress = 64f * scale
    val actions = if (trimming) 48f else 0f
    return DimensionColumns(name, level, maxOf(available, name + level + progress + actions))
}

@Composable
internal fun DimensionsHeader(
    trim: Boolean,
    hasDimensions: Boolean,
    onToggleTrim: () -> Unit,
    onAdd: () -> Unit,
) {
    val palette = LocalAppPalette.current
    PlanSectionHeader(title = "维度") {
        IconToggleButton(
            checked = trim,
            onCheckedChange = { onToggleTrim() },
            enabled = hasDimensions,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_trash),
                contentDescription = if (trim) "结束删除维度" else "删除维度",
                tint = when {
                    !hasDimensions -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    trim -> Color(ensureContrast(palette.semantic.danger, palette.card, 3.0))
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
        }
        IconButton(onClick = onAdd) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = "添加维度",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun DimensionRow(
    dim: Dimension,
    total: Double,
    trim: Boolean,
    scrollState: ScrollState,
    nameColumnWidth: Float,
    onRename: () -> Unit,
    onSetProgress: () -> Unit,
    onSetLevel: () -> Unit,
    onDelete: () -> Unit,
) {
    val level = DimensionValue.levelOf(total)
    val progress = DimensionValue.levelProgress(total)
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Space.L)) {
        val columns = dimensionColumns(maxWidth.value, fontScale, trim, nameColumnWidth)
        Row(
            modifier = Modifier.horizontalScroll(scrollState)
                .width(columns.row.dp)
                .heightIn(min = Size.TOUCH_TARGET_MIN),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = dim.name,
                fontSize = TypeScale.BODY,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .width(columns.name.dp)
                    .heightIn(min = Size.TOUCH_TARGET_MIN)
                    .combinedClickable(
                        onClick = {},
                        onLongClickLabel = "重命名维度",
                        onLongClick = onRename,
                    )
                    .padding(vertical = Space.M),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Size.TOUCH_TARGET_MIN)
                    .semantics {
                        progressBarRangeInfo = ProgressBarRangeInfo(progress.toFloat(), 0f..100f)
                    }
                    .combinedClickable(
                        onClick = {},
                        onLongClickLabel = "编辑维度进度",
                        onLongClick = onSetProgress,
                    )
                    .padding(horizontal = Space.S),
                contentAlignment = Alignment.Center,
            ) {
                ProgressBarMini(progress = progress)
                Text(
                    text = "$progress%",
                    fontSize = TypeScale.CAPTION,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = Space.XS),
                )
            }
            Text(
                text = "Lv.$level",
                fontSize = TypeScale.CAPTION,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .width(columns.level.dp)
                    .heightIn(min = Size.TOUCH_TARGET_MIN)
                    .combinedClickable(
                        onClick = {},
                        onLongClickLabel = "编辑维度等级",
                        onLongClick = onSetLevel,
                    )
                    .padding(vertical = Space.M),
            )
            if (trim) {
                IconButton(onClick = onDelete) {
                    Icon(
                        painter = painterResource(R.drawable.ic_trash),
                        contentDescription = "删除${dim.name}",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgressBarMini(progress: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .background(
                MaterialTheme.colorScheme.surfaceContainerHighest,
                RoundedCornerShape(Radius.SM),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0, 100) / 100f)
                .height(10.dp)
                .background(
                    Color(dimensionProgressColor(progress)),
                    RoundedCornerShape(Radius.SM),
                ),
        )
    }
}
