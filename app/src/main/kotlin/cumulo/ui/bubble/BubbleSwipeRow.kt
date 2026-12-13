package cumulo.ui.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.border
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import app.cumulo.mobile.R
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.taskRowHeight

/** One page owns openKey, so parent cards and subtasks share one revealed action row. */
@Composable
fun BubbleSwipeRow(
    rowKey: String,
    openKey: String?,
    onOpenChange: (String?) -> Unit,
    onSelect: (() -> Unit)? = null,
    onEdit: () -> Unit,
    onSubtask: (() -> Unit)? = null,
    onDelete: () -> Unit,
    onClick: () -> Unit,
    enabledDrag: Boolean = false,
    onDragStart: (Float) -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: (Float) -> Unit = {},
    onDragCancel: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    accessibilityLabel: String = "任务",
    modifier: Modifier = Modifier,
    onDragPointer: (Float, Float) -> Unit = { _, _ -> },
    content: @Composable (Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val actionWidth = Size.SWIPE_ACTION * if (onSubtask != null) 3 else 2
    val actionWidthPx = with(density) { actionWidth.toPx() }
    var topInRoot by remember { mutableStateOf(0f) }
    var pointerOriginX by remember { mutableStateOf(0f) }
    var pointerOriginY by remember { mutableStateOf(0f) }
    var widthPx by remember { mutableStateOf(0f) }
    var offset by remember(rowKey) { mutableStateOf(0f) }
    var offsetAtDown by remember(rowKey) { mutableStateOf(0f) }
    var suppressClick by remember(rowKey) { mutableStateOf(false) }
    LaunchedEffect(openKey, rowKey, actionWidthPx) {
        offset = if (openKey == rowKey) -actionWidthPx else 0f
    }
    Box(
        modifier = modifier.fillMaxWidth().height(taskRowHeight())
            .onSizeChanged { widthPx = it.width.toFloat() }
            .onGloballyPositioned { topInRoot = it.positionInRoot().y },
    ) {
        Row(
            modifier = Modifier.matchParentSize()
                .alpha((-offset / actionWidthPx).coerceIn(0f, 1f))
                .clip(RoundedCornerShape(Radius.SM))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            horizontalArrangement = Arrangement.End,
        ) {
            SwipeAction("编辑", R.drawable.ic_edit, MaterialTheme.colorScheme.primary) {
                onOpenChange(null)
                onEdit()
            }
            if (onSubtask != null) {
                SwipeAction("添加子任务", R.drawable.ic_subtask, MaterialTheme.colorScheme.tertiary) {
                    onOpenChange(null)
                    onSubtask()
                }
            }
            SwipeAction("删除", R.drawable.ic_trash, MaterialTheme.colorScheme.error) {
                onOpenChange(null)
                onDelete()
            }
        }
        Box(
            modifier = Modifier.fillMaxWidth()
                .offset { IntOffset(offset.roundToInt(), 0) }
                .onGloballyPositioned {
                    val position = it.positionInRoot()
                    pointerOriginX = position.x
                    pointerOriginY = position.y
                }
                .bubbleGestures(
                    enabledDrag = enabledDrag,
                    onGestureStart = {
                        suppressClick = false
                        offsetAtDown = offset
                    },
                    onSwipeOffset = { dx ->
                        suppressClick = true
                        offset = if (offsetAtDown == 0f && dx > 0f) {
                            if (onSelect != null) dx * 0.2f else 0f
                        } else (offsetAtDown + dx).coerceIn(-actionWidthPx, 0f)
                    },
                    onSwipeCommit = { dx ->
                        val threshold = widthPx * SWIPE_FRACTION
                        if (offsetAtDown != 0f && dx > 0f) {
                            offset = 0f
                            onOpenChange(null)
                        } else when {
                            dx > threshold -> {
                                offset = 0f
                                onOpenChange(null)
                                onSelect?.invoke()
                            }
                            dx < -threshold -> {
                                offset = -actionWidthPx
                                onOpenChange(rowKey)
                            }
                            else -> {
                                offset = if (openKey == rowKey && dx <= 0f) -actionWidthPx else {
                                    onOpenChange(null)
                                    0f
                                }
                            }
                        }
                    },
                    onLongPressDragStart = { localY ->
                        val rootY = topInRoot + localY
                        suppressClick = true
                        offset = 0f
                        onOpenChange(null)
                        onDragStart(rootY)
                    },
                    onLongPressDrag = onDrag,
                    onLongPressDragEnd = onDragEnd,
                    onLongPressDragCancel = onDragCancel,
                    onLongPressDragPointer = { x, y -> onDragPointer(pointerOriginX + x, pointerOriginY + y) },
                ),
        ) {
            content(
                Modifier.fillMaxWidth().combinedClickable(
                    onLongClick = onLongClick?.let { action ->
                        {
                            suppressClick = true
                            onOpenChange(null)
                            action()
                        }
                    },
                    onLongClickLabel = onLongClick?.let { "编辑" },
                    onClick = {
                        if (suppressClick) suppressClick = false
                        else if (openKey != null) onOpenChange(null)
                        else onClick()
                    },
                ).semantics {
                    customActions = buildList {
                        add(CustomAccessibilityAction("编辑$accessibilityLabel") {
                            onOpenChange(null)
                            onEdit()
                            true
                        })
                        onSubtask?.let { addAction ->
                            add(CustomAccessibilityAction("添加子任务") {
                                onOpenChange(null)
                                addAction()
                                true
                            })
                        }
                        add(CustomAccessibilityAction("删除$accessibilityLabel") {
                            onOpenChange(null)
                            onDelete()
                            true
                        })
                        onSelect?.let { select ->
                            add(CustomAccessibilityAction("选择$accessibilityLabel") {
                                onOpenChange(null)
                                select()
                                true
                            })
                        }
                    }
                },
            )
            if (openKey == rowKey) {
                Box(
                    Modifier.matchParentSize().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onOpenChange(null) },
                )
            }
        }
    }
}

private const val SWIPE_FRACTION = 0.20f

@Composable
private fun SwipeAction(
    label: String,
    icon: Int,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.width(Size.SWIPE_ACTION).fillMaxHeight()
            .background(lerp(MaterialTheme.colorScheme.surfaceContainerHigh, tint, 0.16f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(Size.ICON_MD))
    }
}
