package cumulo.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cumulo.core.streak.StreakCalculator
import cumulo.ui.Destination
import cumulo.ui.components.retainedSelection
import cumulo.ui.bubble.BatchActionBar
import cumulo.ui.bubble.BubbleCard
import cumulo.ui.bubble.BubbleSwipeRow
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
fun HabitPage(
    state: PageState,
    modifier: Modifier = Modifier,
    onEdit: (ItemRow) -> Unit = {},
) {
    val ui = state.observe()
    val run = state.launcher()
    var selectedIds by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    var swipeOpenKey by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val today = java.time.LocalDate.now()
    LaunchedEffect(ui.loaded, ui.habits) {
        if (Destination.HABIT in ui.loaded) {
            selectedIds = retainedSelection(ui.habits.map { it.item.id }.toSet(), selectedIds)
        }
    }
    // 只数习惯自己的完成日期：全局完成日期会把任务也算成"连续"。
    val streak = remember(ui.habitCompletionDates, today) {
        StreakCalculator.continuity(ui.habitCompletionDates, today)
    }
    val (monthDone, monthPlanned) = ui.habitMonth

    Column(modifier = modifier.fillMaxSize().padding(top = Space.S)) {
        SectionCard(modifier = Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize()) {
                if (ui.habits.isNotEmpty()) {
                    HabitStats(streak = streak, monthDone = monthDone, monthPlanned = monthPlanned)
                }
                if (ui.habits.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(Space.XL),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无习惯",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = TypeScale.CAPTION,
                            lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(bottom = Space.S),
                    ) {
                        itemsIndexed(ui.habits, key = { _, row -> row.item.id }) { _, row ->
                            BubbleSwipeRow(
                                rowKey = row.item.id,
                                openKey = swipeOpenKey,
                                onOpenChange = { swipeOpenKey = it },
                                onSelect = {
                                    selectedIds = selectedIds.toggle(row.item.id)
                                    swipeOpenKey = null
                                },
                                onEdit = {
                                    swipeOpenKey = null
                                    onEdit(row)
                                },
                                onDelete = {
                                    swipeOpenKey = null
                                    run { state.delete(row.item.id) }
                                },
                                accessibilityLabel = "习惯",
                                onClick = {
                                    if (selectedIds.isNotEmpty()) {
                                        selectedIds = selectedIds.toggle(row.item.id)
                                    } else {
                                        onEdit(row)
                                    }
                                },
                                modifier = Modifier.padding(horizontal = Space.M, vertical = Space.XS),
                            ) { contentModifier ->
                                BubbleCard(
                                    timeLabel = row.timeLabel,
                                    title = row.item.title,
                                    status = row.displayStatus,
                                    values = row.values,
                                    dimensions = ui.dimensions,
                                    meta = listOfNotNull(
                                        habitMeta(
                                            streak = ui.habitStreaks[row.item.id] ?: 0,
                                            week = ui.habitWeek[row.item.id],
                                        ),
                                        "今日未安排".takeIf { row.occurrenceId == null },
                                    ).joinToString(" · ").ifBlank { null },
                                    selected = selectedIds.contains(row.item.id),
                                    statusEnabled = row.occurrenceId != null,
                                    modifier = contentModifier,
                                    onToggleDone = {
                                        if (row.occurrenceId != null) run { state.toggleDone(row) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        val selectedRows = ui.habits.filter {
            selectedIds.contains(it.item.id) && it.occurrenceId != null
        }
        val allDone = selectedRows.isNotEmpty() && selectedRows.all { it.isDone }
        BatchActionBar(
            count = selectedIds.size,
            onComplete = {
                run {
                    state.setDoneBatch(selectedRows, !allDone)
                    selectedIds = emptySet()
                }
            },
            onDelete = {
                val rows = ui.habits.filter { selectedIds.contains(it.item.id) }
                run {
                    state.deleteBatch(rows.map { it.item.id })
                    selectedIds = emptySet()
                }
            },
            onCancel = { selectedIds = emptySet() },
            onInvert = {
                selectedIds = ui.habits.map { it.item.id }
                    .filterNot { it in selectedIds }
                    .toSet()
                swipeOpenKey = null
            },
            completionIsUndo = allDone,
            completionEnabled = selectedRows.isNotEmpty() && selectedRows.size == selectedIds.size,
        )
    }
}

private fun Set<String>.toggle(id: String): Set<String> =
    if (id in this) this - id else this + id

private fun habitMeta(streak: Int, week: Pair<Int, Int>?): String? {
    if (streak <= 0 && week == null) return null
    val parts = mutableListOf<String>()
    if (streak > 0) parts += "连续 $streak 天"
    if (week != null) parts += "本周 ${week.first}/${week.second}"
    return parts.joinToString(" · ")
}

@Composable
private fun HabitStats(
    streak: Int,
    monthDone: Int,
    monthPlanned: Int,
) {
    val rate = if (monthPlanned <= 0) null else (monthDone * 100 / monthPlanned)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.L, vertical = Space.S),
    ) {
        Text(
            text = "连续 $streak 天",
            fontSize = TypeScale.SECTION,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = if (rate == null) "本月暂无安排" else "本月完成率 $rate%",
            fontSize = TypeScale.CAPTION,
            lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
