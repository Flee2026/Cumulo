package cumulo.ui.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import cumulo.core.model.Dimension
import cumulo.core.rules.Constants
import cumulo.ui.theme.Radius
import cumulo.ui.theme.controlBorderOn
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import kotlin.math.abs

@Composable
fun EditorSection(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(Radius.SM))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radius.SM)),
    ) {
        Text(
            text = title,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = Space.S),
            textAlign = TextAlign.Start,
            fontSize = TypeScale.CAPTION,
            lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.material3.HorizontalDivider(
            modifier = Modifier.padding(horizontal = Space.M),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Column(
            modifier = Modifier.padding(Space.M),
            verticalArrangement = Arrangement.spacedBy(Space.XS / 2),
        ) {
            content()
        }
    }
}

@Composable
fun EditorChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.RadioButton,
    compactFrame: Boolean = false,
    compactWidth: Dp? = null,
    touchHeight: Dp? = null,
    centeredLabel: Boolean = true,
    horizontalContentPadding: Dp = Space.XS,
    shape: Shape = RoundedCornerShape(Radius.BUTTON),
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalAppPalette.current
    val selection = Color(palette.selectionColor)
    Box(
        modifier = modifier
            .then(if (compactWidth != null) Modifier.width(compactWidth) else Modifier.fillMaxWidth())
            .then(if (touchHeight == null) Modifier.heightIn(min = Size.TOUCH_TARGET_MIN) else Modifier.height(touchHeight))
            .clickable(role = role, onClick = onClick)
            .semantics {
                if (role == Role.Checkbox) toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
                else this.selected = selected
            }
            .padding(vertical = 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = (if (compactFrame) Modifier.wrapContentWidth() else Modifier.fillMaxWidth())
                .heightIn(min = EDITOR_CHOICE_HEIGHT)
                .background(if (selected) selection else colors.surfaceContainerHigh, shape)
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) Color(palette.controlBorderOn(palette.card)) else colors.outline,
                    shape,
                )
                .padding(horizontal = horizontalContentPadding, vertical = 0.dp),
            contentAlignment = if (centeredLabel) Alignment.Center else Alignment.CenterStart,
        ) {
            Text(
                text = label,
                fontSize = TypeScale.CAPTION,
                lineHeight = 16.sp,
                color = if (selected) Color(palette.onSelection) else colors.onSurface,
                textAlign = if (centeredLabel) TextAlign.Center else TextAlign.Start,
                maxLines = 1,
            )
        }
    }
}

/** Equal-width choices wrap as a balanced grid instead of hiding options in a horizontal list. */
@Composable
fun <T> EditorChoiceGrid(
    options: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    onSelect: (T) -> Unit,
    role: Role = Role.RadioButton,
    compact: Boolean = true,
    fixedColumns: Int? = null,
    touchHeight: Dp? = null,
    horizontalContentPadding: Dp = Space.XS,
    shape: Shape = RoundedCornerShape(Radius.BUTTON),
    fixedItemSpacing: Dp = Space.S,
) {
    if (options.isEmpty()) return
    val longest = options.maxOf { label(it).length }
    val gridGap = when {
        compact && fixedColumns != null -> 0.dp
        compact -> Space.S
        else -> Space.XS
    }
    val minimumWidth = with(LocalDensity.current) {
        maxOf(Size.TOUCH_TARGET_MIN, TypeScale.CAPTION.toDp() * longest + horizontalContentPadding * 2)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val capacity = ((maxWidth + gridGap) / (minimumWidth + gridGap)).toInt().coerceIn(1, options.size)
        val columnCount = fixedColumns?.coerceIn(1, options.size) ?: capacity
        if (compact) {
            val itemWidth = minimumWidth
            val optionRows = options.chunked(columnCount)
            Column(
                modifier = if (role == Role.RadioButton) Modifier.selectableGroup() else Modifier,
                verticalArrangement = Arrangement.spacedBy(
                    if (fixedColumns != null) Space.XS / 2 else gridGap,
                ),
            ) {
                optionRows.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gridGap, Alignment.CenterHorizontally),
                    ) {
                        row.forEach { option ->
                            if (fixedColumns == null) {
                                EditorChoice(
                                    label(option), selected(option), { onSelect(option) },
                                    role = role,
                                    compactFrame = true,
                                    compactWidth = itemWidth,
                                    touchHeight = touchHeight,
                                    horizontalContentPadding = horizontalContentPadding,
                                    shape = shape,
                                )
                            } else {
                                EditorChoice(
                                    label(option), selected(option), { onSelect(option) },
                                    modifier = Modifier.weight(1f).padding(horizontal = fixedItemSpacing / 2),
                                    role = role,
                                    touchHeight = touchHeight ?: Size.TOUCH_TARGET_MIN,
                                    horizontalContentPadding = 0.dp,
                                    shape = shape,
                                )
                            }
                        }
                        if (fixedColumns != null) {
                            repeat(columnCount - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        } else {
            val rows = (options.size + columnCount - 1) / columnCount
            val columns = (options.size + rows - 1) / rows
            Column(
                modifier = if (role == Role.RadioButton) Modifier.selectableGroup() else Modifier,
                verticalArrangement = Arrangement.spacedBy(gridGap),
            ) {
                options.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                        row.forEach { option ->
                            EditorChoice(
                                label(option), selected(option), { onSelect(option) },
                                Modifier.weight(1f), role, touchHeight = touchHeight,
                                horizontalContentPadding = horizontalContentPadding,
                                shape = shape,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TimeEditor(
    minute: Int?,
    second: Int?,
    currentTime: java.time.LocalTime,
    onChange: (Int?, Int?) -> Unit,
) = TimeEditor(minute, second, currentTime, onScrolling = {}, onChange = onChange)

@Composable
fun TimeEditor(
    minute: Int?,
    second: Int?,
    currentTime: java.time.LocalTime,
    onScrolling: (Boolean) -> Unit,
    onChange: (Int?, Int?) -> Unit,
) {
    EditorSection("时间") {
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(Space.XS / 2),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.XS),
            ) {
                EditorChoice(
                    "设置时间", minute != null, {
                        if (minute == null) {
                            onChange(currentTime.hour * Constants.MINUTE_PER_HOUR + currentTime.minute, currentTime.second)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                EditorChoice(
                    "不设时间", minute == null, { onChange(null, null) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (minute != null) MinuteWheelPicker(minute, second, onChange, onScrolling = onScrolling)
        }
    }
}

/** Shared by task and habit editors. */
@Composable
fun DimensionScoreEditor(
    dimensions: List<Dimension>,
    values: Map<String, Double>,
    onChange: (Map<String, Double>) -> Unit,
) {
    if (dimensions.isEmpty()) return
    var selectedKey by remember(dimensions) {
        mutableStateOf(dimensions.firstOrNull { it.key in values }?.key ?: dimensions.firstOrNull()?.key)
    }
    EditorSection("维度") {
        EditorChoiceGrid(
            dimensions,
            { it.name },
            { selectedKey == it.key },
            { selectedKey = it.key },
            horizontalContentPadding = Space.M,
        )
        dimensions.firstOrNull { it.key == selectedKey }?.let { dimension ->
            DimensionStarRating(
                dimension = dimension,
                stars = values[dimension.key]?.toInt() ?: 0,
                onChange = { score ->
                    onChange(if (score == 0) values - dimension.key else values + (dimension.key to score.toDouble()))
                },
            )
        }
    }
}

@Composable
fun NumberWheelColumn(
    label: String,
    range: Int,
    value: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    cyclic: Boolean = false,
    twoDigits: Boolean = false,
    showLabel: Boolean = true,
    showSelectionFrame: Boolean = true,
    onScrolling: (Boolean) -> Unit = {},
) {
    val start = (if (cyclic) 50 * range else 0) + value.coerceIn(0, range - 1)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    val scope = rememberCoroutineScope()
    val currentOnPick by rememberUpdatedState(onPick)
    val currentOnScrolling by rememberUpdatedState(onScrolling)
    val currentValue by rememberUpdatedState(value)
    val currentRange by rememberUpdatedState(range)
    val rowHeight = numberWheelRowHeight()
    val rowPx = with(LocalDensity.current) { rowHeight.toPx() }
    fun centeredIndex(): Int? {
        val layout = state.layoutInfo
        val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
        return layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
    }
    LaunchedEffect(state) {
        try {
            snapshotFlow { state.isScrollInProgress to centeredIndex()?.rem(currentRange) }
                .distinctUntilChanged().collect { (scrolling, picked) ->
                    if (scrolling) currentOnScrolling(true)
                    else {
                        // Publish the final snapped value before reopening the save action.
                        if (picked != null && picked != currentValue) currentOnPick(picked)
                        currentOnScrolling(false)
                    }
                }
        } finally {
            currentOnScrolling(false)
        }
    }
    LaunchedEffect(value) {
        val center = centeredIndex() ?: return@LaunchedEffect
        if (!state.isScrollInProgress && center % range != value) {
            val index = if (cyclic) center - center % range + value else value
            state.scrollToItem(index.coerceIn(0, if (cyclic) range * 100 - 1 else range - 1))
        }
    }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.S)) {
        if (showLabel) Text(label, fontSize = TypeScale.CAPTION, lineHeight = TypeScale.CAPTION_LINE_HEIGHT, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.fillMaxWidth().height(rowHeight * 3)) {
            if (showSelectionFrame) NumberWheelSelectionFrame(Modifier.align(Alignment.Center))
            LazyColumn(
                state = state,
                flingBehavior = fling,
                contentPadding = PaddingValues(vertical = rowHeight),
                modifier = Modifier.fillMaxWidth().height(rowHeight * 3).semantics { contentDescription = label },
            ) {
                items(if (cyclic) range * 100 else range) { index ->
                    val item = index % range
                    val layout = state.layoutInfo
                    val info = layout.visibleItemsInfo.firstOrNull { it.index == index }
                    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
                    val distance = info?.let { abs(it.offset + it.size / 2f - center) / rowPx } ?: 1f
                    val selected = distance < 0.5f
                    Box(
                        modifier = Modifier.fillMaxWidth().height(rowHeight)
                            .clickable {
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    currentOnScrolling(true)
                                    var completed = false
                                    try {
                                        state.animateScrollToItem(index)
                                        completed = true
                                    } finally {
                                        if (!state.isScrollInProgress) {
                                            if (completed) centeredIndex()?.rem(currentRange)?.let {
                                                if (it != currentValue) currentOnPick(it)
                                            }
                                            currentOnScrolling(false)
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (twoDigits) "%02d".format(item) else item.toString(),
                            fontSize = TypeScale.BODY,
                            lineHeight = TypeScale.BODY_LINE_HEIGHT,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) Color(LocalAppPalette.current.onSelection) else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.graphicsLayer {
                                val scale = 1f - distance.coerceIn(0f, 1f) * 0.12f
                                scaleX = scale
                                scaleY = scale
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun numberWheelRowHeight(): Dp = maxOf(
    Size.TOUCH_TARGET_MIN,
    cumulo.ui.theme.textLineHeight(TypeScale.BODY, TypeScale.BODY_LINE_HEIGHT) + Space.M,
)

@Composable
internal fun NumberWheelSelectionFrame(modifier: Modifier = Modifier) {
    val palette = LocalAppPalette.current
    Box(modifier.fillMaxWidth().height(numberWheelRowHeight())
        .background(Color(palette.selectionColor), RoundedCornerShape(Radius.SM))
        .border(1.dp, Color(palette.controlBorderOn(palette.card)), RoundedCornerShape(Radius.SM)))
}

@Composable
internal fun WheelColumnDividers(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val x1 = size.width / 3f
        val x2 = size.width * 2f / 3f
        drawLine(color, Offset(x1, 0f), Offset(x1, size.height), 1.dp.toPx())
        drawLine(color, Offset(x2, 0f), Offset(x2, size.height), 1.dp.toPx())
    }
}

private val EDITOR_CHOICE_HEIGHT = 40.dp
