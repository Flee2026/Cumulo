package cumulo.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import cumulo.core.time.LocalDateResolver
import cumulo.ui.TimelineFocus
import cumulo.ui.bubble.BubbleCard
import cumulo.ui.bubble.BubbleSwipeRow
import cumulo.ui.bubble.SubtaskList
import cumulo.ui.theme.BorderWidth
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import java.time.LocalDate

enum class TimelineFilter(val label: String) {
    ALL("全部"), PENDING("未完成"), DONE("已完成"),
}

internal fun filterScheduleRows(rows: List<ItemRow>, filter: TimelineFilter): List<ItemRow> = when (filter) {
    TimelineFilter.ALL -> rows
    TimelineFilter.PENDING -> rows.filter { !it.isDone }
    TimelineFilter.DONE -> rows.filter { it.isDone }
}

internal sealed interface TimelineEntry {
    data class Bubble(val row: ItemRow) : TimelineEntry
    data class Hour(val hour: Int) : TimelineEntry
}

internal fun timelineEntries(rows: List<ItemRow>): List<TimelineEntry> {
    val out = ArrayList<TimelineEntry>(rows.size * 2)
    var previousHour: Int? = null
    for (row in rows) {
        val hour = row.minuteOfDay / 60
        if (hour != previousHour) out += TimelineEntry.Hour(hour)
        out += TimelineEntry.Bubble(row)
        previousHour = hour
    }
    return out
}

@Composable
internal fun Timeline(
    state: PageState,
    rows: List<ItemRow>,
    modifier: Modifier = Modifier,
    selection: Set<String>,
    openKey: String?,
    onOpenChange: (String?) -> Unit,
    onToggleSelect: (ItemRow) -> Unit,
    onEdit: (ItemRow) -> Unit,
    onSubtask: (ItemRow) -> Unit,
    onDelete: (ItemRow) -> Unit,
    onClick: (ItemRow) -> Unit,
    expandedParentId: String?,
    onToggleSubtask: (ItemRow) -> Unit,
    onDeleteSubtask: (ItemRow) -> Unit,
    onEditSubtask: (ItemRow) -> Unit,
    onToggleDone: (ItemRow) -> Unit,
    onDragStart: (ItemRow, Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    focus: TimelineFocus? = null,
    onFocusConsumed: () -> Unit = {},
    dragActive: Boolean = false,
    onDragPointer: (Float, Float) -> Unit = { _, _ -> },
    onListAtTopChanged: (Boolean) -> Unit = {},
    bottomPadding: Dp = 0.dp,
) {
    val listState = rememberLazyListState()
    val reportTop by rememberUpdatedState(onListAtTopChanged)
    LaunchedEffect(listState) {
        snapshotFlow { !listState.canScrollBackward }.collect { reportTop(it) }
    }
    val today = LocalDate.now().toString()
    // Keeping the same mounted source node also keeps pointer delivery outside its bounds.
    val frozenRows = remember(dragActive) { rows.toList() }
    val sourceRows = if (dragActive) frozenRows else rows
    val entries = remember(sourceRows) { timelineEntries(sourceRows) }
    val displayedRows by rememberUpdatedState(sourceRows)
    val dragging by rememberUpdatedState(dragActive)
    val isToday = state.selectedDate.toString() == today

    LaunchedEffect(isToday, state.selectedDate) {
        if (dragging || focus != null || !isToday || entries.isEmpty()) return@LaunchedEffect
        val now = LocalDateResolver.atZone(System.currentTimeMillis(), java.time.ZoneId.systemDefault().id)
        val minute = now.hour * 60 + now.minute
        val index = entries.indexOfFirst { it is TimelineEntry.Bubble && it.row.minuteOfDay >= minute }
        if (!dragging && index >= 0) listState.scrollToItem(index)
    }
    LaunchedEffect(focus, dragActive) {
        if (dragActive) return@LaunchedEffect
        val target = focus ?: return@LaunchedEffect
        state.selectDate(target.date)
        state.reload()
        val targetRows = snapshotFlow { displayedRows }.first { it == state.timeline }
        val targetEntries = timelineEntries(targetRows)
        val index = targetEntries.indexOfFirst {
            it is TimelineEntry.Bubble && it.row.minuteOfDay >= target.minute
        }.let { if (it < 0) targetEntries.indexOfLast { e -> e is TimelineEntry.Bubble } else it }
        if (index >= 0) listState.scrollToItem(index)
        onFocusConsumed()
    }
    Box(modifier.fillMaxSize()) {
        if (entries.isEmpty()) EmptyHint("当日暂无任务")
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = Size.SCROLL_BOTTOM_GAP + bottomPadding),
        ) {
            itemsIndexed(entries, key = { _, entry ->
                when (entry) {
                    is TimelineEntry.Bubble -> entry.row.key
                    is TimelineEntry.Hour -> "hour-${entry.hour}"
                }
            }) { index, entry ->
                when (entry) {
                    is TimelineEntry.Hour -> HourMarker(entry)
                    is TimelineEntry.Bubble -> {
                        val previous = entries.getOrNull(index - 1) as? TimelineEntry.Bubble
                        val next = entries.getOrNull(index + 1) as? TimelineEntry.Bubble
                        ScheduleTaskCard(
                            state, entry.row, selection, openKey, onOpenChange, onToggleSelect,
                            onEdit, onSubtask, onDelete, onClick, expandedParentId,
                            onToggleSubtask, onDeleteSubtask, onEditSubtask, onToggleDone,
                            onDragStart, onDrag, onDragEnd, onDragCancel, onDragPointer,
                            flatTopCorners = previous?.row?.minuteOfDay == entry.row.minuteOfDay,
                            flatBottomCorners = next?.row?.minuteOfDay == entry.row.minuteOfDay,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TodoList(
    state: PageState,
    selection: Set<String>,
    openKey: String?,
    onOpenChange: (String?) -> Unit,
    onToggleSelect: (ItemRow) -> Unit,
    onEdit: (ItemRow) -> Unit,
    onSubtask: (ItemRow) -> Unit,
    onDelete: (ItemRow) -> Unit,
    onClick: (ItemRow) -> Unit,
    expandedParentId: String?,
    onToggleSubtask: (ItemRow) -> Unit,
    onDeleteSubtask: (ItemRow) -> Unit,
    onEditSubtask: (ItemRow) -> Unit,
    onToggleDone: (ItemRow) -> Unit,
    onDragStart: (ItemRow, Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
    rows: List<ItemRow> = state.todos,
    dragActive: Boolean = false,
    onDragPointer: (Float, Float) -> Unit = { _, _ -> },
    onListAtTopChanged: (Boolean) -> Unit = {},
    bottomPadding: Dp = 0.dp,
) {
    val listState = rememberLazyListState()
    val reportTop by rememberUpdatedState(onListAtTopChanged)
    LaunchedEffect(listState) {
        snapshotFlow { !listState.canScrollBackward }.collect { reportTop(it) }
    }
    val frozenRows = remember(dragActive) { rows.toList() }
    val sourceRows = if (dragActive) frozenRows else rows
    Box(modifier.fillMaxSize()) {
        if (sourceRows.isEmpty()) EmptyHint("暂无待办")
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = Size.SCROLL_BOTTOM_GAP + bottomPadding),
        ) {
            itemsIndexed(sourceRows, key = { _, row -> row.key }) { index, row ->
                val previous = sourceRows.getOrNull(index - 1)
                val next = sourceRows.getOrNull(index + 1)
                ScheduleTaskCard(
                    state, row, selection, openKey, onOpenChange, onToggleSelect,
                    onEdit, onSubtask, onDelete, onClick, expandedParentId,
                    onToggleSubtask, onDeleteSubtask, onEditSubtask, onToggleDone,
                    onDragStart, onDrag, onDragEnd, onDragCancel, onDragPointer,
                    flatTopCorners = previous?.minuteOfDay == row.minuteOfDay,
                    flatBottomCorners = next?.minuteOfDay == row.minuteOfDay,
                )
            }
        }
    }
}

@Composable
private fun ScheduleTaskCard(
    state: PageState,
    row: ItemRow,
    selection: Set<String>,
    openKey: String?,
    onOpenChange: (String?) -> Unit,
    onToggleSelect: (ItemRow) -> Unit,
    onEdit: (ItemRow) -> Unit,
    onSubtask: (ItemRow) -> Unit,
    onDelete: (ItemRow) -> Unit,
    onClick: (ItemRow) -> Unit,
    expandedParentId: String?,
    onToggleSubtask: (ItemRow) -> Unit,
    onDeleteSubtask: (ItemRow) -> Unit,
    onEditSubtask: (ItemRow) -> Unit,
    onToggleDone: (ItemRow) -> Unit,
    onDragStart: (ItemRow, Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onDragPointer: (Float, Float) -> Unit,
    flatTopCorners: Boolean,
    flatBottomCorners: Boolean,
) {
    val expanded = expandedParentId == row.item.id
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.L)) {
        BubbleSwipeRow(
            rowKey = row.key,
            openKey = openKey,
            onOpenChange = onOpenChange,
            onSelect = { onToggleSelect(row) },
            onEdit = { onEdit(row) },
            onSubtask = { onSubtask(row) },
            onDelete = { onDelete(row) },
            accessibilityLabel = if (row.occurrenceId != null) "习惯" else "任务",
            onClick = { onClick(row) },
            enabledDrag = true,
            onDragStart = { onDragStart(row, it) },
            onDrag = onDrag,
            onDragEnd = { onDragEnd() },
            onDragCancel = onDragCancel,
            onDragPointer = onDragPointer,
        ) { inner ->
            BubbleCard(
                timeLabel = row.timeLabel,
                title = row.item.title,
                status = row.displayStatus,
                values = row.values,
                dimensions = state.dimensions,
                selected = row.key in selection,
                flatTopCorners = flatTopCorners,
                flatBottomCorners = flatBottomCorners,
                modifier = inner,
                onToggleDone = { onToggleDone(row) },
            )
        }
        if (expanded) {
            Box(Modifier.padding(start = Space.S)) {
                SubtaskList(
                    subtasks = state.subtasksOf(row.item.id),
                    onToggle = onToggleSubtask,
                    onEdit = onEditSubtask,
                    onDelete = onDeleteSubtask,
                    openKey = openKey,
                    onOpenChange = onOpenChange,
                )
            }
        }
    }
}

@Composable
internal fun HourMarker(entry: TimelineEntry.Hour) {
    val markerHeight = maxOf(Size.HOUR_MARKER_HEIGHT,
        cumulo.ui.theme.textLineHeight(TypeScale.CAPTION, TypeScale.CAPTION_LINE_HEIGHT) + Space.S)
    Box(Modifier.fillMaxWidth().height(markerHeight).padding(horizontal = Space.L),
        contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(BorderWidth.THIN)
            .background(MaterialTheme.colorScheme.outlineVariant))
        Text("%02d:00".format(entry.hour), fontSize = TypeScale.CAPTION,
            lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = Space.S))
    }
}
