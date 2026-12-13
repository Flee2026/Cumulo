package cumulo.ui.pages

// 这里承担四件事：日期过滤、写操作后的立即对账、完成态以实例为准、计划表格落库。


import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cumulo.app.AppContainer
import cumulo.ui.Destination
import cumulo.ui.selectedDateAfterLocalDayChange
import cumulo.core.model.Dimension
import cumulo.core.model.ItemStatus
import cumulo.core.model.Occurrence
import cumulo.core.model.displayStatus
import android.net.Uri
import cumulo.data.ExportFormat
import cumulo.data.ImportPlan
import cumulo.data.dryRunFrom
import cumulo.data.writeTo

data class CumuloUiState(
    val dimensions: List<Dimension> = emptyList(),
    val dimensionTotals: Map<String, Double> = emptyMap(),
    val selectedDate: java.time.LocalDate = java.time.LocalDate.now(),
    val calendarMonth: java.time.LocalDate = selectedDate.withDayOfMonth(1),
    val calendarTaskDates: Set<String> = emptySet(),
    val timeline: List<ItemRow> = emptyList(),
    val todos: List<ItemRow> = emptyList(),
    val habits: List<ItemRow> = emptyList(),
    val plans: List<ItemRow> = emptyList(),
    val subtasks: Map<String, List<ItemRow>> = emptyMap(),
    val holidays: Map<String, cumulo.core.calendar.Holidays.DeclaredDays> = emptyMap(),
    val completionByDate: Map<String, Int> = emptyMap(),
    val plannedByDate: Map<String, Int> = emptyMap(),
    val habitStreaks: Map<String, Int> = emptyMap(),
    val habitCompletionDates: Set<String> = emptySet(),
    val habitWeek: Map<String, Pair<Int, Int>> = emptyMap(),
    val habitMonth: Pair<Int, Int> = 0 to 0,
    val trash: List<ItemRow> = emptyList(),
    val revision: Int = 0,
    val operationError: String? = null,
    val loading: Boolean = false,
    val loaded: Set<Destination> = emptySet(),
    val loadError: String? = null,
)

/** Shared lifecycle state and screen actions for the local workspace. */
class PageState(
    context: Context,
    private val container: AppContainer,
) : ViewModel() {
    @android.annotation.SuppressLint("StaticFieldLeak")
    internal val context: Context = context.applicationContext
    internal val itemsRepo = container.queries.items
    internal val dimRepo = container.queries.dimensions
    internal val occRepo = container.queries.occurrences
    internal val eventsRepo = container.queries.events
    internal val schedulesRepo = container.queries.schedules
    internal val sink = container.commands
    private val settingsRepo = container.queries.settings

    private val _uiState = MutableStateFlow(CumuloUiState())
    val uiState: StateFlow<CumuloUiState> = _uiState.asStateFlow()
    private val current get() = _uiState.value
    private var activeDestination = Destination.DEFAULT
    private var trashVisible = false
    private val reloadMutex = Mutex()
    @Composable
    fun observe(): CumuloUiState = uiState.collectAsStateWithLifecycle().value
    val dimensions get() = current.dimensions
    val dimensionTotals get() = current.dimensionTotals
    val selectedDate get() = current.selectedDate
    val timeline get() = current.timeline
    val todos get() = current.todos
    val habits get() = current.habits
    val plans get() = current.plans
    val subtasks get() = current.subtasks
    val holidays get() = current.holidays
    val completionByDate get() = current.completionByDate
    val plannedByDate get() = current.plannedByDate
    val habitStreaks get() = current.habitStreaks
    val habitCompletionDates get() = current.habitCompletionDates
    val habitWeek get() = current.habitWeek
    val habitMonth get() = current.habitMonth
    val trash get() = current.trash
    val revision get() = current.revision

    fun launch(block: suspend () -> Unit) = launch(block) {}

    fun launch(block: suspend () -> Unit, onSuccess: () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onSuccess { onSuccess() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                _uiState.update { it.copy(operationError = "操作未完成，请重试。") }
            }
        }
    }

    fun dismissOperationError() {
        _uiState.update { it.copy(operationError = null) }
    }

    class Factory(private val context: Context, private val container: AppContainer) :
        ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PageState(context.applicationContext, container) as T
    }

    suspend fun activate(destination: Destination, showTrash: Boolean, cleanExpiredTrash: Boolean) {
        reloadMutex.withLock {
            activeDestination = destination
            trashVisible = showTrash
            withContext(Dispatchers.IO) {
                if (cleanExpiredTrash) sink.record(
                    cumulo.core.command.PurgeTrash(System.currentTimeMillis()),
                )
                reloadWithFeedback()
            }
        }
    }

    suspend fun reload() = reloadMutex.withLock { withContext(Dispatchers.IO) { reloadWithFeedback() } }

    private fun reloadWithFeedback() {
        _uiState.update { it.copy(loading = true, loadError = null) }
        try {
            reloadActive()
            _uiState.update { it.copy(loaded = it.loaded + activeDestination) }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            _uiState.update { it.copy(loadError = "加载失败，请重试。") }
        } finally {
            _uiState.update { it.copy(loading = false) }
        }
    }

    private fun reloadActive() {
        when (activeDestination) {
            Destination.SCHEDULE -> reloadSchedule()
            Destination.HABIT -> reloadHabits()
            Destination.PLAN -> reloadPlans()
            Destination.SETTINGS -> if (trashVisible) reloadTrash()
        }
    }

    private fun commitState(update: CumuloUiState.() -> CumuloUiState) {
        _uiState.update { state -> update(state).copy(revision = state.revision + 1) }
    }

    private fun reloadSchedule() {
        val dims = dimRepo.all()
        val date = selectedDate
        val dateText = date.toString()
        val timelineItems = itemsRepo.timelineOf(dateText)
        val occurrences = occRepo.onDate(dateText)
        val todoItems = itemsRepo.todos(dateText)
        val itemIdBySchedule = schedulesRepo.itemIdsOf(occurrences.mapNotNull { it.scheduleId })
        val occurrenceItems = itemsRepo.itemsByIds(itemIdBySchedule.values)
        val itemByScheduleId = itemIdBySchedule.mapNotNull { (scheduleId, itemId) ->
            occurrenceItems[itemId]?.let { scheduleId to it }
        }.toMap()
        val subtaskItems = itemsRepo.subtasksOf(
            (timelineItems + occurrenceItems.values + todoItems).map { it.id },
        )
        val allIds = (
            timelineItems + occurrenceItems.values + todoItems + subtaskItems.values.flatten()
            ).map { it.id }.distinct()
        val values = itemsRepo.dimensionValuesOf(allIds)
        val rows = buildScheduleItemRows(timelineItems, occurrences, itemByScheduleId, values, ::occurrenceSecond)
        val todoRows = todoItems.map { ItemRow(it, values[it.id].orEmpty()) }
        val monthStart = current.calendarMonth
        val holidays = dimRepo.holidaysIn(
            monthStart.minusDays(7).toString(),
            monthStart.withDayOfMonth(monthStart.lengthOfMonth()).plusDays(7).toString(),
        )
        val taskDates = itemsRepo.taskDatesIn(monthStart.toString(), monthStart.withDayOfMonth(monthStart.lengthOfMonth()).toString())
        val subtaskRows = subtaskItems.mapValues { (_, items) ->
            items.map { ItemRow(it, values[it.id].orEmpty()) }
        }
        commitState {
            if (selectedDate != date) return@commitState this
            copy(
                dimensions = dims,
                timeline = rows,
                todos = todoRows,
                subtasks = subtaskRows,
                holidays = if (calendarMonth == monthStart) holidays else this.holidays,
                calendarTaskDates = if (calendarMonth == monthStart) taskDates else calendarTaskDates,
            )
        }
    }

    private fun reloadHabits() {
        val dims = dimRepo.all()
        val habitItems = itemsRepo.habits()
        val today = java.time.LocalDate.now()
        val todayOccurrences = occRepo.onDate(today.toString())
        val itemIdBySchedule = schedulesRepo.itemIdsOf(todayOccurrences.mapNotNull { it.scheduleId })
        val values = itemsRepo.dimensionValuesOf(habitItems.map { it.id })
        val occurrenceByItem = todayOccurrences.mapNotNull { occurrence ->
            itemIdBySchedule[occurrence.scheduleId]?.let { it to occurrence }
        }.toMap()
        val rows = habitItems.map { item ->
            val occurrence = occurrenceByItem[item.id]
            ItemRow(
                item = item,
                values = values[item.id].orEmpty(),
                occurrenceId = occurrence?.id,
                occurrenceMinute = occurrence?.localMinute,
                occurrenceStatus = occurrence?.status?.displayStatus() ?: ItemStatus.PENDING,
                occurrenceSecond = occurrence?.let(::occurrenceSecond),
            )
        }
        val yearStart = today.withDayOfYear(1).toString()
        val datesBySubject = eventsRepo.datesBySubject(yearStart)
        val streaks = rows.associate { row ->
            row.item.id to cumulo.core.streak.StreakCalculator.continuity(
                datesBySubject[row.item.id] ?: emptySet(), today,
            )
        }
        val habitDates = rows.flatMapTo(HashSet()) { datesBySubject[it.item.id].orEmpty() }
        val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(
            java.time.DayOfWeek.MONDAY,
        ))
        val week = occRepo.statusByItem(monday.toString(), monday.plusDays(6).toString())
        val monthStart = today.withDayOfMonth(1)
        val monthRows = occRepo.statusByItem(
            monthStart.toString(), monthStart.withDayOfMonth(today.lengthOfMonth()).toString(),
        )
        val month = monthRows.values.sumOf { it.first } to monthRows.values.sumOf { it.second }
        commitState {
            copy(
                dimensions = dims,
                habits = rows,
                habitStreaks = streaks,
                habitCompletionDates = habitDates,
                habitWeek = week,
                habitMonth = month,
            )
        }
    }

    private fun reloadPlans() {
        val dims = dimRepo.all()
        val totals = dimRepo.totals()
        val planItems = itemsRepo.plans()
        val planValues = itemsRepo.dimensionValuesOf(planItems.map { it.id })
        val plans = planItems.map { ItemRow(it, planValues[it.id].orEmpty()) }
        val today = java.time.LocalDate.now()
        val yearStart = today.withDayOfYear(1).toString()
        val yearEnd = today.withDayOfYear(today.lengthOfYear()).toString()
        val completed = eventsRepo.completionCountsByDate(yearStart, yearEnd)
        val planned = HashMap<String, Int>()
        itemsRepo.plannedCountsByDate(yearStart, yearEnd)
            .forEach { (date, count) -> planned[date] = (planned[date] ?: 0) + count }
        occRepo.countsByDate(yearStart, yearEnd)
            .forEach { (date, count) -> planned[date] = (planned[date] ?: 0) + count }
        commitState {
            copy(
                dimensions = dims,
                dimensionTotals = totals,
                plans = plans,
                completionByDate = completed,
                plannedByDate = planned,
            )
        }
    }

    private fun reloadTrash() {
        val rows = itemsRepo.trashRoots().map { ItemRow(it, emptyMap()) }
        commitState { copy(trash = rows) }
    }

    private fun occurrenceSecond(occurrence: Occurrence): Int =
        schedulesRepo.byId(occurrence.scheduleId)?.anchorTz?.let {
            occurrenceSecondAt(occurrence.dueAtUtc, it)
        } ?: 0

    fun selectDate(date: java.time.LocalDate) {
        _uiState.update { it.copy(selectedDate = date, calendarMonth = date.withDayOfMonth(1)) }
    }

    fun followLocalDateChange(previousToday: java.time.LocalDate, currentToday: java.time.LocalDate) {
        _uiState.update { state ->
            val next = selectedDateAfterLocalDayChange(state.selectedDate, previousToday, currentToday)
            if (next == state.selectedDate) state
            else state.copy(selectedDate = next, calendarMonth = next.withDayOfMonth(1))
        }
    }

    suspend fun loadCalendarMonth(month: java.time.LocalDate) {
        val requested = month.withDayOfMonth(1)
        _uiState.update { it.copy(calendarMonth = requested) }
        withContext(Dispatchers.IO) {
            val end = requested.withDayOfMonth(requested.lengthOfMonth())
            val holidays = dimRepo.holidaysIn(requested.minusDays(7).toString(), end.plusDays(7).toString())
            val taskDates = itemsRepo.taskDatesIn(requested.toString(), end.toString())
            _uiState.update {
                if (it.calendarMonth == requested) it.copy(holidays = holidays, calendarTaskDates = taskDates) else it
            }
        }
    }

    suspend fun loadSettings(): Pair<Boolean, Boolean> = withContext(Dispatchers.IO) {
        settingsRepo.notificationsEnabled() to settingsRepo.muted()
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        settingsRepo.setNotificationsEnabled(enabled)
    }

    suspend fun setMuted(muted: Boolean) = withContext(Dispatchers.IO) {
        settingsRepo.setMuted(muted)
        settingsRepo.setChannelsMuted(muted)
    }

    suspend fun previewImport(uri: Uri) = withContext(Dispatchers.IO) {
        container.markdownIo.dryRunFrom(context, uri)
    }

    suspend fun importPlan(plan: ImportPlan) = withContext(Dispatchers.IO) {
        container.markdownIo.importFrom(context, plan)
    }

    suspend fun exportTo(uri: Uri, format: ExportFormat) = withContext(Dispatchers.IO) {
        container.markdownIo.writeTo(context, uri, format)
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) { container.clearAll(context) }

    suspend fun resetToDefaults() = withContext(Dispatchers.IO) { container.resetToDefaults(context) }

    fun subtasksOf(parentId: String): List<ItemRow> = subtasks[parentId].orEmpty()


}

fun PageState.launcher(): (suspend () -> Unit) -> Unit = { block -> launch(block) }
