package cumulo.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch
import cumulo.ui.components.DialogActions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import cumulo.ui.TimelineFocus
import cumulo.ui.bubble.AddSubtaskDialog
import cumulo.ui.bubble.BatchActionBar
import cumulo.ui.theme.controlBorderOn
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
fun SchedulePage(
    state: PageState,
    modifier: Modifier = Modifier,
    calendarExpanded: Boolean = false,
    onCalendarExpandedChange: (Boolean) -> Unit = {},
    filter: TimelineFilter = TimelineFilter.ALL,
    onFilterChange: (TimelineFilter) -> Unit = {},
    onEdit: (ItemRow) -> Unit,
    focus: TimelineFocus? = null,
    onFocusConsumed: () -> Unit = {},
) {
    val ui = state.observe()
    val palette = LocalAppPalette.current
    val run = state.launcher()
    val listStateHolder = rememberSaveableStateHolder()
    val dragCoordinator = remember { AllDayDragCoordinator() }
    var dropFocus by remember { mutableStateOf<TimelineFocus?>(null) }
    var savedDate by rememberSaveable { mutableStateOf(ui.selectedDate.toString()) }
    var segment by rememberSaveable { mutableStateOf(Segment.TIMELINE) }
    var expandedParentId by rememberSaveable { mutableStateOf<String?>(null) }
    var addSubtaskParent by remember { mutableStateOf<ItemRow?>(null) }
    var editingSubtask by remember { mutableStateOf<ItemRow?>(null) }
    LaunchedEffect(expandedParentId, ui.revision) {
        val id = expandedParentId ?: return@LaunchedEffect
        if (state.subtasksOf(id).isEmpty()) expandedParentId = null
    }
    var confirmDelete by remember { mutableStateOf<ItemRow?>(null) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    var selectionBarHeightPx by remember { mutableStateOf(0) }

    LaunchedEffect(ui.selectedDate, segment, filter) {
        dragCoordinator.cancel()
        selected = emptySet()
        openKey = null
        expandedParentId = null
    }
    LaunchedEffect(Unit) {
        val restoredDate = runCatching { java.time.LocalDate.parse(savedDate) }.getOrNull()
        if (restoredDate != null && restoredDate != ui.selectedDate) {
            state.selectDate(restoredDate)
            run { state.reload() }
        }
    }
    LaunchedEffect(ui.selectedDate) { savedDate = ui.selectedDate.toString() }
    val visibleTimeline = remember(ui.timeline, filter) {
        filterScheduleRows(ui.timeline, filter)
    }
    val visibleTodos = remember(ui.todos, filter) { filterScheduleRows(ui.todos, filter) }
    val selectableRows = if (segment == Segment.TIMELINE) visibleTimeline else visibleTodos
    LaunchedEffect(selectableRows) { selected = selected.intersect(selectableRows.map { it.key }.toSet()) }
    fun toggle(row: ItemRow) {
        selected = if (row.key in selected) selected - row.key else selected + row.key
    }

    LaunchedEffect(focus) {
        if (focus != null) {
            savedDate = focus.date.toString()
            segment = Segment.TIMELINE
            onFilterChange(TimelineFilter.ALL)
            selected = emptySet()
            openKey = null
            expandedParentId = null
            addSubtaskParent = null
        }
    }

    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val calendar = remember { CalendarCollapseState(calendarExpanded) }
    calendar.gestureThresholdPx = with(density) { CalendarCollapseState.GESTURE_THRESHOLD_DP.dp.toPx() }
    val selectionBarHeight = if (selected.isNotEmpty()) with(density) { selectionBarHeightPx.toDp() } else 0.dp
    var scheduleClipBottomRoot by remember { mutableStateOf(Float.POSITIVE_INFINITY) }
    val reportCalendar by rememberUpdatedState(onCalendarExpandedChange)
    val calendarDragState = rememberDraggableState { delta ->
        val movement = calendar.gestureDelta(delta, atTop = calendar.listAtTop)
        if (movement != 0f) calendar.consume(movement, atTop = calendar.listAtTop)
    }
    fun settleCalendar(expanded: Boolean) {
        calendar.resetDownwardPull()
        calendar.animation?.cancel()
        if (!calendar.draggingTask) calendar.animation = scope.launch {
            calendar.settle(expanded)
            reportCalendar(expanded)
        }
    }
    val onCalendarDragStopped: (Float) -> Unit = { velocity ->
        val expanded = if (calendar.fraction > 0f || calendar.gestureActivated) {
            calendarSettleExpanded(calendar.fraction, velocity / density.density, calendar.gestureActivated)
        } else false
        settleCalendar(expanded)
    }
    LaunchedEffect(calendarExpanded) {
        // A restored/external choice is applied without replacing the measured calendar node.
        settleCalendar(calendarExpanded)
    }
    LaunchedEffect(dragCoordinator.session != null) {
        calendar.draggingTask = dragCoordinator.session != null
        if (!calendar.draggingTask && calendar.fraction > 0f && calendar.fraction < 1f) {
            settleCalendar(calendarSettleExpanded(calendar.fraction, 0f, calendar.gestureActivated))
        }
    }
    DisposableEffect(calendar) { onDispose { calendar.animation?.cancel(); dragCoordinator.cancel() } }
    val nestedScroll = remember(calendar, density.density) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && available.y < 0f) {
                    val movement = calendar.gestureDelta(available.y, atTop = calendar.listAtTop)
                    if (movement == 0f) Offset.Zero else {
                        val applied = calendar.consume(movement)
                        Offset(0f, (applied / CalendarCollapseState.DRAG_RESISTANCE).coerceIn(available.y, 0f))
                    }
                } else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                calendar.listAtTop = true
                val movement = calendar.gestureDelta(available.y, atTop = true)
                if (movement <= 0f) return Offset.Zero
                val applied = calendar.consume(movement, atTop = true)
                val rawApplied = applied / CalendarCollapseState.DRAG_RESISTANCE
                return if (rawApplied > 0f) Offset(0f, rawApplied.coerceAtMost(available.y)) else Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                calendar.resetDownwardPull()
                return Velocity.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (calendar.draggingTask || calendar.fullHeight <= 0f) return Velocity.Zero
                val involved = calendar.gestureActivated && (
                    available.y < 0f && calendar.fraction > 0f ||
                        available.y > 0f && calendar.listAtTop && calendar.fraction < 1f
                    )
                if (!involved) return Velocity.Zero
                val expanded = calendarSettleExpanded(
                    calendar.fraction,
                    calendarFingerVelocityFromScroll(available.y) / density.density,
                    calendar.gestureActivated,
                )
                settleCalendar(expanded)
                calendar.animation?.join()
                // When collapse finishes, pass the remaining upward fling on to the list.
                return if (!expanded && available.y < 0f) Velocity.Zero else Velocity(0f, available.y)
            }
        }
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize().padding(top = Space.S).nestedScroll(nestedScroll).semantics {
        customActions = listOf(CustomAccessibilityAction(
            if (calendar.fraction >= .5f) "收起日历" else "展开日历",
        ) {
            if (calendar.draggingTask) false else {
                settleCalendar(calendar.fraction < .5f)
                true
            }
        })
    }) {
        val viewportHeight = maxHeight
        val calendarTravelPx = calendar.fullHeight.coerceAtLeast(0f)
        val parentOffsetPx = if (calendar.fullHeight <= 0f) 0f else
            -calendarTravelPx * (1f - calendar.fraction)
        val taskCardTopPx = parentOffsetPx + calendar.fullHeight
        val taskCardHeight = with(density) {
            schedulePanelHeightPx(viewportHeight.toPx(), taskCardTopPx).toDp()
        }
        Box(Modifier.fillMaxSize().clipToBounds().onGloballyPositioned { coordinates ->
            val position = coordinates.positionInRoot()
            scheduleClipBottomRoot = position.y + coordinates.size.height
        }) {
        Column(
            Modifier.fillMaxWidth()
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .offset { IntOffset(0, parentOffsetPx.roundToInt()) },
        ) {
        Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).clipToBounds()
            .draggable(
                state = calendarDragState,
                orientation = Orientation.Vertical,
                enabled = !calendar.draggingTask,
                onDragStopped = { velocity -> onCalendarDragStopped(velocity) },
            )) {
            Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                .onSizeChanged {
                    calendar.fullHeight = it.height.toFloat()
                }) {
                SectionCard {
                    MiniCalendar(
                        month = ui.calendarMonth,
                        taskDates = ui.calendarTaskDates,
                        selected = ui.selectedDate,
                        holidays = ui.holidays,
                        onSelect = { d ->
                            savedDate = d.toString()
                            state.selectDate(d)
                            selected = emptySet()
                            run { state.reload() }
                        },
                        onMonthChange = { month -> run { state.loadCalendarMonth(month) } },
                    )
                }
            }
        }
        SectionCard(modifier = Modifier.height(taskCardHeight)) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.L, vertical = Space.S)
                        .draggable(
                            state = calendarDragState,
                            orientation = Orientation.Vertical,
                            enabled = !calendar.draggingTask,
                            onDragStopped = { velocity -> onCalendarDragStopped(velocity) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        for (s in Segment.entries) {
                            SegmentedButton(
                                selected = segment == s,
                                icon = {},
                                onClick = {
                                    segment = s
                                    selected = emptySet()
                                    openKey = null
                                },
                                shape = RoundedCornerShape(Radius.BUTTON),
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = Color(palette.selectionColor),
                                    activeContentColor = Color(palette.onSelection),
                                    inactiveContentColor = MaterialTheme.colorScheme.onSurface,
                                    activeBorderColor = Color(palette.controlBorderOn(palette.card)),
                                    inactiveBorderColor = MaterialTheme.colorScheme.outline,
                                ),
                            ) { Text(s.label, fontSize = TypeScale.CAPTION) }
                        }
                    }
                }
                val startDrag: (ItemRow, Float) -> Unit = { row, rootY ->
                    selected = emptySet()
                    openKey = null
                    addSubtaskParent = null
                    calendar.freeze()
                    dragCoordinator.begin(row, ui.selectedDate, rootY, ui.timeline, density = density.density)
                }
                val finishDrag: () -> Unit = {
                    when (val plan = dragCoordinator.finish()) {
                        is DropPlan.Place -> run {
                            state.placeAt(plan.row, plan.date, plan.minute)
                            savedDate = plan.date.toString()
                            segment = Segment.TIMELINE
                            onFilterChange(TimelineFilter.ALL)
                            dropFocus = TimelineFocus(plan.date, plan.minute)
                        }
                        DropPlan.NoOp -> Unit
                    }
                }
                val rowModifier = Modifier.fillMaxSize()
                // 时间线与待办对「点气泡」的语义完全相同：选择态下切换选中，否则展开子任务。
                val onRowClick: (ItemRow) -> Unit = { row ->
                    if (selected.isNotEmpty()) toggle(row)
                    else if (state.subtasksOf(row.item.id).isNotEmpty()) {
                        expandedParentId = if (expandedParentId == row.item.id) null else row.item.id
                    }
                }
                val selectedRows = selectableRows.filter { it.key in selected }
                val allDone = selectedRows.isNotEmpty() && selectedRows.all { it.isDone }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (segment == Segment.TIMELINE) {
                        listStateHolder.SaveableStateProvider("timeline") {
                            Timeline(
                                modifier = rowModifier,
                                state = state,
                                rows = visibleTimeline,
                                selection = selected,
                                openKey = openKey,
                                onOpenChange = { openKey = it },
                                onToggleSelect = { toggle(it) },
                                onEdit = onEdit,
                                onSubtask = { addSubtaskParent = it },
                                onDelete = { confirmDelete = it },
                                onClick = onRowClick,
                                expandedParentId = expandedParentId,
                                onToggleSubtask = { sub -> run { state.toggleSubtask(sub.item.id) } },
                                onDeleteSubtask = { sub -> run { state.delete(sub.item.id) } },
                                onEditSubtask = { editingSubtask = it },
                                onToggleDone = { run { state.toggleDone(it) } },
                                onDragStart = startDrag,
                                onDrag = dragCoordinator::move,
                                onDragPointer = dragCoordinator::pointer,
                                onDragEnd = finishDrag,
                                onDragCancel = dragCoordinator::cancel,
                                dragActive = dragCoordinator.session != null,
                                onListAtTopChanged = { calendar.listAtTop = it },
                                bottomPadding = selectionBarHeight,
                                focus = focus ?: dropFocus,
                                onFocusConsumed = {
                                    if (focus != null) onFocusConsumed() else dropFocus = null
                                },
                            )
                        }
                    } else {
                        listStateHolder.SaveableStateProvider("todo") {
                            TodoList(
                                modifier = rowModifier,
                                state = state,
                                rows = visibleTodos,
                                selection = selected,
                                openKey = openKey,
                                onOpenChange = { openKey = it },
                                onToggleSelect = { toggle(it) },
                                onEdit = onEdit,
                                onSubtask = { addSubtaskParent = it },
                                onDelete = { confirmDelete = it },
                                onClick = onRowClick,
                                expandedParentId = expandedParentId,
                                onToggleSubtask = { sub -> run { state.toggleSubtask(sub.item.id) } },
                                onDeleteSubtask = { sub -> run { state.delete(sub.item.id) } },
                                onEditSubtask = { editingSubtask = it },
                                onToggleDone = { run { state.toggleDone(it) } },
                                onDragStart = startDrag,
                                onDrag = dragCoordinator::move,
                                onDragPointer = dragCoordinator::pointer,
                                onDragEnd = finishDrag,
                                onDragCancel = dragCoordinator::cancel,
                                dragActive = dragCoordinator.session != null,
                                onListAtTopChanged = { calendar.listAtTop = it },
                                bottomPadding = selectionBarHeight,
                            )
                        }
                    }

                    if (dragCoordinator.session != null) {
                        AllDayScheduleOverlay(
                            dragCoordinator,
                            ui.dimensions,
                            rows = ui.timeline,
                            visibleBottomRoot = scheduleClipBottomRoot,
                        )
                    }
                    BatchActionBar(
                        count = selected.size,
                        onComplete = {
                            val rows = selectedRows
                            state.launch(block = {
                                state.setDoneBatch(rows, !allDone)
                            }, onSuccess = { selected = emptySet() })
                        },
                        onDelete = {
                            val ids = selectedRows.map { it.item.id }.distinct()
                            state.launch(block = {
                                state.deleteBatch(ids)
                            }, onSuccess = { selected = emptySet() })
                        },
                        onCancel = { selected = emptySet() },
                        onInvert = {
                            selected = selectableRows.map { it.key }.filterNot { it in selected }.toSet()
                            openKey = null
                        },
                        completionIsUndo = allDone,
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .onSizeChanged { selectionBarHeightPx = it.height }
                            .draggable(
                                state = calendarDragState,
                                orientation = Orientation.Vertical,
                                enabled = !calendar.draggingTask,
                                onDragStopped = { velocity -> onCalendarDragStopped(velocity) },
                            ),
                    )
                }
            }
        }
        }
        }
    }

    addSubtaskParent?.let { parent ->
        AddSubtaskDialog(
            parentTitle = parent.item.title,
            onDismiss = { addSubtaskParent = null },
            onConfirm = { title ->
                addSubtaskParent = null
                expandedParentId = parent.item.id
                run { state.createBubble(title, null, emptyMap(), parentId = parent.item.id) }
            },
        )
    }
    editingSubtask?.let { row ->
        SubtaskRenameDialog(
            initial = row.item.title,
            onDismiss = { editingSubtask = null },
            onConfirm = { title ->
                editingSubtask = null
                run { state.renameSubtask(row, title) }
            },
        )
    }
    confirmDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除任务") },
            text = {
                Text(
                    if (state.subtasksOf(row.item.id).isEmpty()) {
                        "移入回收站，3 天内可恢复。"
                    } else {
                        "任务及 ${state.subtasksOf(row.item.id).size} 个子任务移入回收站，3 天内可恢复。"
                    },
                )
            },
            confirmButton = {
                DialogActions(
                    onDismiss = { confirmDelete = null },
                    onConfirm = {
                        confirmDelete = null
                        run { state.delete(row.item.id) }
                    },
                    confirmLabel = "删除",
                    destructive = true,
                )
            },
        )
    }
}

internal fun schedulePanelHeightPx(viewportHeightPx: Float, panelTopPx: Float): Float =
    (viewportHeightPx - panelTopPx).coerceAtLeast(0f)

@Composable
private fun SubtaskRenameDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var title by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑子任务") },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("子任务名称") },
                singleLine = true,
            )
        },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { onConfirm(title.trim()) },
                confirmEnabled = title.trim().isNotEmpty(),
            )
        },
    )
}

private enum class Segment(val label: String) {
    TIMELINE("时间线"),
    TODO("待办"),
}

@Composable
internal fun EmptyHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(Size.EMPTY_HINT),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = TypeScale.CAPTION,
            lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}
