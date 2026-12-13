package cumulo.ui.pages

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import cumulo.ui.components.DialogActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight

import app.cumulo.mobile.R
import cumulo.core.calendar.Holidays
import cumulo.core.theme.ColorMath
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import cumulo.ui.theme.ensureContrast
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import cumulo.ui.bubble.NumberWheelSelectionFrame
import cumulo.ui.bubble.numberWheelRowHeight

@Composable
fun MiniCalendar(
    month: LocalDate,
    selected: LocalDate,
    holidays: Map<String, Holidays.DeclaredDays>,
    taskDates: Set<String> = emptySet(),
    onSelect: (LocalDate) -> Unit,
    onMonthChange: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    val today = LocalDate.now()
    val cellHeight = calendarCellHeight()
    val dividerColor = Color(if (palette.darkTheme) 0xFFFFFFFF.toInt() else 0xFFBFC3C5.toInt())
    var displayMonth by rememberSaveable { mutableStateOf(month.withDayOfMonth(1).toString()) }
    var observedSelectionMonth by rememberSaveable {
        mutableStateOf(month.withDayOfMonth(1).toString())
    }
    var showMonthEditor by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(month.year, month.monthValue) {
        val selectedMonth = month.withDayOfMonth(1).toString()
        if (observedSelectionMonth != selectedMonth) {
            displayMonth = selectedMonth
            observedSelectionMonth = selectedMonth
        }
    }
    val displayedMonth = remember(displayMonth, month) {
        runCatching { LocalDate.parse(displayMonth).withDayOfMonth(1) }.getOrElse {
            month.withDayOfMonth(1)
        }
    }
    val pickerYearRange = remember(today.year) { calendarYearRange(today.year) }
    var pickerYear by rememberSaveable(displayedMonth.toString()) { mutableIntStateOf(displayedMonth.year) }
    var pickerMonth by rememberSaveable(displayedMonth.toString()) { mutableIntStateOf(displayedMonth.monthValue) }

    Column(
        modifier = modifier
            .padding(horizontal = Space.L, vertical = Space.S)
            .pointerInput(displayedMonth) {
                var drag = 0f
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, amount -> drag += amount },
                    onDragEnd = {
                        if (kotlin.math.abs(drag) > size.width * 0.15f) {
                            val next = displayedMonth.plusMonths(if (drag < 0) 1 else -1)
                            displayMonth = next.toString()
                            onMonthChange(next)
                        }
                        drag = 0f
                    },
                    onDragCancel = { drag = 0f },
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Size.CALENDAR_HEADER),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = {
                val previous = displayedMonth.minusMonths(1)
                displayMonth = previous.toString()
                onMonthChange(previous)
            }) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left),
                    contentDescription = "上个月",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Size.ICON_MD),
                )
            }
            Box(
                modifier = Modifier.heightIn(min = Size.TOUCH_TARGET_MIN).clickable {
                    pickerYear = calendarPickerYear(displayedMonth.year, pickerYearRange)
                    pickerMonth = displayedMonth.monthValue
                    showMonthEditor = true
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${displayedMonth.year}.${displayedMonth.monthValue.toString().padStart(2, '0')}",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = TypeScale.BODY,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            IconButton(onClick = {
                val next = displayedMonth.plusMonths(1)
                displayMonth = next.toString()
                onMonthChange(next)
            }) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = "下个月",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Size.ICON_MD),
                )
            }
        }
        Spacer(Modifier.height(Space.XS))
        androidx.compose.material3.HorizontalDivider(color = dividerColor, thickness = 1.dp)
        Spacer(Modifier.height(Space.XS))
        val first = displayedMonth.withDayOfMonth(1)
        val leadingBlanks = first.dayOfWeek.value - 1
        val days = displayedMonth.lengthOfMonth()
        // Keep the timeline position stable when changing months.
        val rows = 6
        androidx.compose.foundation.layout.Box(
            modifier = Modifier.fillMaxWidth().drawBehind {
                val line = 1.dp.toPx()
                val cellHeightPx = cellHeight.toPx()
                for (column in 1..6) {
                    val x = size.width * column / 7f
                    drawLine(dividerColor, androidx.compose.ui.geometry.Offset(x, 0f),
                        androidx.compose.ui.geometry.Offset(x, cellHeightPx * (rows + 1)), line)
                }
                for (row in 1..rows) {
                    val y = cellHeightPx * row
                    drawLine(dividerColor, androidx.compose.ui.geometry.Offset(0f, y),
                        androidx.compose.ui.geometry.Offset(size.width, y), line)
                }
                val edge = line / 2f
                val bottom = cellHeightPx * (rows + 1) - edge
                drawLine(dividerColor, androidx.compose.ui.geometry.Offset(edge, edge),
                    androidx.compose.ui.geometry.Offset(size.width - edge, edge), line)
                drawLine(dividerColor, androidx.compose.ui.geometry.Offset(edge, edge),
                    androidx.compose.ui.geometry.Offset(edge, bottom), line)
                drawLine(dividerColor, androidx.compose.ui.geometry.Offset(size.width - edge, edge),
                    androidx.compose.ui.geometry.Offset(size.width - edge, bottom), line)
                drawLine(dividerColor, androidx.compose.ui.geometry.Offset(edge, bottom),
                    androidx.compose.ui.geometry.Offset(size.width - edge, bottom), line)
            },
        ) {
            Column {
                Row(modifier = Modifier.fillMaxWidth().height(cellHeight)) {
                    for (label in listOf("一", "二", "三", "四", "五", "六", "日")) {
                        Box(Modifier.weight(1f).height(cellHeight), contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                fontSize = TypeScale.CAPTION,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                for (r in 0 until rows) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (c in 0 until 7) {
                            val index = r * 7 + c
                            val dayNum = index - leadingBlanks + 1
                            if (dayNum < 1 || dayNum > days) {
                                Spacer(Modifier.weight(1f).height(cellHeight))
                                continue
                            }
                            val date = first.withDayOfMonth(dayNum)
                            val iso = date.toString()
                            val declared = holidays[iso] ?: Holidays.DeclaredDays()
                            val festivals = Holidays.festivalNames(date, declared)
                            val tone = calendarTone(date, today, declared, festivals.isNotEmpty())
                            val dateColor = when (tone) {
                                CalendarTone.PAST -> MaterialTheme.colorScheme.onSurfaceVariant
                                CalendarTone.FESTIVAL -> Color(palette.calendarFestival)
                                CalendarTone.HOLIDAY -> Color(palette.calendarHoliday)
                                CalendarTone.NORMAL -> MaterialTheme.colorScheme.onSurface
                            }
                            val hasTask = iso in taskDates
                            val labelColor = if (hasTask) Color(ensureContrast(palette.semantic.danger, palette.card)) else dateColor
                            val label = festivals.firstOrNull() ?: Holidays.labelOf(date, declared)
                            DayCell(
                                day = dayNum,
                                selected = date == selected,
                                isToday = date == today,
                                dateColor = dateColor,
                                hasTask = hasTask,
                                labels = listOfNotNull(label?.let { it to labelColor }),
                                onClick = { onSelect(date) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showMonthEditor) {
        AlertDialog(
            onDismissRequest = { showMonthEditor = false },
            title = { Text("选择月份") },
            text = {
                val wheelHeight = numberWheelRowHeight() * 3
                Box(Modifier.fillMaxWidth().height(wheelHeight)) {
                    NumberWheelSelectionFrame(Modifier.align(Alignment.Center))
                    Row(Modifier.fillMaxWidth().height(wheelHeight)) {
                        CalendarWheelColumn(
                            range = pickerYearRange,
                            value = pickerYear,
                            format = { "$it 年" },
                            onPick = { pickerYear = it },
                            modifier = Modifier.weight(1f),
                        )
                        CalendarWheelColumn(
                            range = 1..12,
                            value = pickerMonth,
                            format = { "$it 月" },
                            onPick = { pickerMonth = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    CalendarWheelColumnDivider(Modifier.fillMaxSize())
                }
            },
            confirmButton = {
                DialogActions(
                    onDismiss = { showMonthEditor = false },
                    confirmLabel = "确定",
                    onConfirm = {
                        val newMonth = LocalDate.of(pickerYear, pickerMonth, 1)
                        displayMonth = newMonth.toString()
                        onMonthChange(newMonth)
                        showMonthEditor = false
                    },
                )
            },
        )
    }
}

@Composable
private fun CalendarWheelColumn(
    range: IntRange,
    value: Int,
    format: (Int) -> String,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetIndex = (value - range.first).coerceIn(0, range.last - range.first)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = targetIndex)
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    val rowHeight = numberWheelRowHeight()
    val rowPx = with(LocalDensity.current) { rowHeight.toPx() }
    val scope = rememberCoroutineScope()
    fun centeredIndex(): Int? {
        val layout = state.layoutInfo
        val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
        return layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
    }
    LaunchedEffect(state, range) {
        snapshotFlow { state.isScrollInProgress to centeredIndex() }
            .distinctUntilChanged()
            .collect { (scrolling, index) ->
                if (!scrolling) index?.let { onPick(range.first + it) }
            }
    }
    LaunchedEffect(value) {
        val centered = centeredIndex() ?: return@LaunchedEffect
        val target = (value - range.first).coerceIn(0, range.last - range.first)
        if (!state.isScrollInProgress && centered != target) state.scrollToItem(target)
    }
    val palette = LocalAppPalette.current
    LazyColumn(
        state = state,
        flingBehavior = fling,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = rowHeight),
        modifier = modifier.height(rowHeight * 3),
    ) {
        items(range.count()) { index ->
            val item = range.first + index
            val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            val center = (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2f
            val distance = info?.let { abs(it.offset + it.size / 2f - center) / rowPx } ?: 1f
            val selected = distance < .5f
            Box(
                modifier = Modifier.fillMaxWidth().height(rowHeight).clickable {
                    scope.launch { state.animateScrollToItem(index) }
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = format(item),
                    fontSize = TypeScale.BODY,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) Color(palette.onSelection) else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        val scale = 1f - distance.coerceIn(0f, 1f) * .12f
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
        }
    }
}

@Composable
private fun CalendarWheelColumnDivider(modifier: Modifier = Modifier) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    androidx.compose.foundation.Canvas(modifier) {
        val x = size.width / 2f
        drawLine(
            color = dividerColor,
            start = androidx.compose.ui.geometry.Offset(x, 0f),
            end = androidx.compose.ui.geometry.Offset(x, size.height),
            strokeWidth = 1.dp.toPx(),
        )
    }
}

internal fun calendarYearRange(currentYear: Int): IntRange {
    val center = currentYear.coerceIn(1, 9999)
    return (center - 10).coerceAtLeast(1)..(center + 10).coerceAtMost(9999)
}

internal fun calendarPickerYear(displayedYear: Int, range: IntRange): Int = displayedYear.coerceIn(range)

internal fun calendarRingColor(
    selected: Boolean,
    selectionColor: Int,
    cardColor: Int,
    lightSurface: Boolean,
    emphasisColor: Int = 0xFF202020.toInt(),
): Int = if (selected) {
    ensureContrast(selectionColor, cardColor, 3.0)
} else if (lightSurface) {
    emphasisColor
} else {
    0xFFFFFFFF.toInt()
}

internal enum class CalendarTone { PAST, FESTIVAL, HOLIDAY, NORMAL }

internal fun calendarTone(
    date: LocalDate,
    today: LocalDate,
    declared: Holidays.DeclaredDays,
    hasFestival: Boolean,
): CalendarTone = when {
    date.isBefore(today) -> CalendarTone.PAST
    hasFestival -> CalendarTone.FESTIVAL
    declared.offDays.any { it.isOffDay } && !Holidays.isMakeupWorkday(declared) -> CalendarTone.HOLIDAY
    else -> CalendarTone.NORMAL
}

@Composable
internal fun DayCell(
    day: Int,
    selected: Boolean,
    isToday: Boolean,
    dateColor: Color,
    hasTask: Boolean,
    labels: List<Pair<String, Color>>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    val frameColor = calendarRingColor(
        selected = selected,
        selectionColor = palette.selectionColor,
        cardColor = palette.card,
        lightSurface = ColorMath.isLight(palette.surface),
        emphasisColor = palette.primary,
    )
    Column(
        modifier = modifier.height(calendarCellHeight()).padding(Space.XS / 2)
            .then(if (selected || isToday) Modifier.border(
                Size.CALENDAR_RING,
                Color(frameColor),
                RectangleShape,
            ) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                contentDescription = buildList {
                    add("${day}日")
                    if (isToday) add("今天")
                    if (hasTask) add("有任务")
                    addAll(labels.map { it.first })
                }.joinToString("，")
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(day.toString(), fontSize = TypeScale.BODY_SM,
            lineHeight = TypeScale.BODY_LINE_HEIGHT, fontWeight = FontWeight.SemiBold, color = dateColor)
        labels.take(1).forEach { (label, labelColor) ->
            Text(label, fontSize = TypeScale.CALENDAR_LABEL,
                lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
                fontWeight = FontWeight.Medium,
                color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun calendarCellHeight() = with(LocalDensity.current) {
    maxOf(Size.TOUCH_TARGET_MIN,
        TypeScale.BODY_LINE_HEIGHT.toDp() + TypeScale.CAPTION_LINE_HEIGHT.toDp() + Space.S)
}
