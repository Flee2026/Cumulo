package cumulo.ui.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cumulo.mobile.R
import cumulo.core.model.Dimension
import cumulo.core.model.ItemStatus
import cumulo.core.rules.Constants
import cumulo.ui.theme.BorderWidth
import cumulo.ui.theme.Chrome
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.LocalIsDarkTheme
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import cumulo.ui.theme.blendColor
import cumulo.ui.theme.ensureContrast
import cumulo.ui.theme.taskRowHeight

/** A stable two-line card; its shared height also drives timeline drag geometry. */
@Composable
fun BubbleCard(
    timeLabel: String?,
    title: String,
    status: ItemStatus,
    values: Map<String, Double>,
    dimensions: List<Dimension>,
    meta: String? = null,
    selected: Boolean = false,
    flatTopCorners: Boolean = false,
    flatBottomCorners: Boolean = false,
    statusEnabled: Boolean = true,
    statusInteractive: Boolean = true,
    bordered: Boolean = true,
    modifier: Modifier = Modifier,
    onToggleDone: () -> Unit = {},
) {
    val palette = LocalAppPalette.current
    val background = palette.bubble
    val borderForeground = palette.on(background)
    val foreground = borderForeground
    val secondary = ensureContrast(blendColor(background, borderForeground, 0.68f), background)
    val score = remember(values, dimensions) {
        dimensions.sortedBy { it.sortOrder }
            .firstOrNull { (values[it.key] ?: 0.0) != 0.0 }
            ?.let { "${it.name} ${trimNumber(values.getValue(it.key))}" }
    }
    val detail = listOfNotNull(timeLabel, score, meta?.takeIf { it.isNotBlank() }).joinToString(" · ")
    val shape = RoundedCornerShape(
        topStart = if (flatTopCorners) 0.dp else Radius.SM,
        topEnd = if (flatTopCorners) 0.dp else Radius.SM,
        bottomStart = if (flatBottomCorners) 0.dp else Radius.SM,
        bottomEnd = if (flatBottomCorners) 0.dp else Radius.SM,
    )
    val selectionOutline = ensureContrast(palette.selectionColor, background, 3.0)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(taskRowHeight())
            .clip(shape)
            .background(Color(background))
            .then(if (bordered) Modifier.drawBehind {
                val stroke = (if (selected) BorderWidth.SELECTED else BorderWidth.THIN).toPx()
                val inset = stroke / 2f
                val left = inset
                val top = inset
                val right = size.width - inset
                val bottom = size.height - inset
                val radius = Radius.SM.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
                val topRadius = if (flatTopCorners) 0f else radius
                val bottomRadius = if (flatBottomCorners) 0f else radius
                val path = Path().apply {
                    if (flatTopCorners) moveTo(right, top) else moveTo(left + topRadius, top)
                    if (!flatTopCorners) lineTo(right - topRadius, top)
                    if (topRadius > 0f) quadraticTo(right, top, right, top + topRadius)
                    lineTo(right, bottom - bottomRadius)
                    if (bottomRadius > 0f) quadraticTo(right, bottom, right - bottomRadius, bottom)
                    else lineTo(right, bottom)
                    lineTo(left + bottomRadius, bottom)
                    if (bottomRadius > 0f) quadraticTo(left, bottom, left, bottom - bottomRadius)
                    else lineTo(left, bottom)
                    lineTo(left, top + topRadius)
                    if (topRadius > 0f) quadraticTo(left, top, left + topRadius, top)
                }
                drawPath(
                    path = path,
                    color = if (selected) Color(selectionOutline)
                    else Color(blendColor(background, borderForeground, 0.14f)),
                    style = Stroke(width = stroke),
                )
            } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = Space.M, end = Space.M, top = Space.S, bottom = Space.S)
                .semantics(mergeDescendants = true) {
                    contentDescription = listOf(title, detail).filter { it.isNotBlank() }.joinToString("，")
                },
        ) {
            Text(
                text = title,
                fontSize = TypeScale.BODY,
                lineHeight = TypeScale.BODY_LINE_HEIGHT,
                color = Color(foreground),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            if (detail.isNotBlank()) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (timeLabel != null) {
                        Text(
                            text = timeLabel,
                            fontSize = TypeScale.CAPTION,
                            lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
                            color = Color(secondary),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    val remaining = listOfNotNull(score, meta?.takeIf { it.isNotBlank() }).joinToString(" · ")
                    if (remaining.isNotBlank()) {
                        Text(
                            text = if (timeLabel == null) remaining else " · $remaining",
                            fontSize = TypeScale.CAPTION,
                            lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
                            color = Color(secondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        BubbleStatusSegment(
            done = status == ItemStatus.DONE,
            onToggle = onToggleDone,
            enabled = statusEnabled,
            interactive = statusInteractive,
            background = background,
        )
    }
}

@Composable
internal fun BubbleStatusSegment(
    done: Boolean,
    onToggle: () -> Unit,
    enabled: Boolean = true,
    interactive: Boolean = true,
    background: Int,
) {
    Box(
        modifier = Modifier
            .width(taskRowHeight())
            .fillMaxHeight()
            .alpha(if (enabled) 1f else 0.38f)
            .then(
                if (enabled && interactive) Modifier.clickable(
                    role = Role.Checkbox,
                    onClickLabel = if (done) "撤销完成" else "完成",
                    onClick = onToggle,
                ) else Modifier,
            )
            .semantics { stateDescription = if (done) "已完成" else "未完成" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(if (done) R.drawable.ic_status_done else R.drawable.ic_status_pending),
            contentDescription = if (interactive) if (done) "撤销完成" else "完成" else null,
            tint = Color(ensureContrast(if (done) Chrome.STATUS_DONE else Chrome.STATUS_PENDING, background, 3.0)),
            modifier = Modifier.size(Size.STATUS_ICON),
        )
    }
}

/** Display formatting only; stored dimension values retain their precision. */
internal fun trimNumber(value: Double): String {
    val text = Constants.fmt6(value)
    return if (text.contains('.')) text.trimEnd('0').trimEnd('.') else text
}
