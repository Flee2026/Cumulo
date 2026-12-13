package cumulo.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import cumulo.core.model.Dimension
import cumulo.core.rules.Constants
import cumulo.core.scheduling.RepeatSpec
import cumulo.ui.bubble.DimensionScoreEditor
import cumulo.ui.bubble.EditorChoiceGrid
import cumulo.ui.bubble.EditorSection
import cumulo.ui.bubble.EditorDialog
import cumulo.ui.bubble.TimeEditor
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
fun HabitEditorDialog(
    dimensions: List<Dimension>,
    initialTitle: String = "",
    initialRepeat: RepeatSpec? = null,
    initialMinute: Int? = null,
    initialSecond: Int? = null,
    initialValues: Map<String, Double> = emptyMap(),
    saving: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String, RepeatSpec, Int?, Int?, Map<String, Double>) -> Unit,
) {
    val isNew = initialTitle.isBlank()
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var repeat by rememberSaveable(initialRepeat) { mutableStateOf(HabitRepeatDraft.from(initialRepeat)) }
    var intervalDaysText by rememberSaveable(initialRepeat) {
        mutableStateOf(HabitRepeatDraft.from(initialRepeat).dayIntervalInput())
    }
    var intervalDaysTouched by rememberSaveable(initialRepeat) { mutableStateOf(false) }
    val repeatMode = repeat.mode
    val weekdays = repeat.weekdays
    val monthDays = repeat.monthDays
    val yearMonths = repeat.yearMonths
    val now = remember { java.time.LocalTime.now() }
    var minute by rememberSaveable { mutableStateOf(initialMinute ?: if (isNew) now.hour * Constants.MINUTE_PER_HOUR + now.minute else null) }
    var second by rememberSaveable { mutableStateOf(initialSecond ?: if (isNew) now.second else null) }
    var values by rememberSaveable { mutableStateOf(initialValues.filterValues { it != 0.0 }.toMap()) }
    var scrollingWheels by remember { mutableStateOf(emptySet<String>()) }
    fun wheelScrolling(key: String, scrolling: Boolean) {
        scrollingWheels = if (scrolling) scrollingWheels + key else scrollingWheels - key
    }

    EditorDialog(
        onDismiss = { if (!saving) onDismiss() },
        title = if (isNew) "新建习惯" else "编辑习惯",
        content = {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                EditorSection("习惯") {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("习惯名称") },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                EditorSection("频率") {
                    EditorChoiceGrid(
                        RepeatMode.entries,
                        { it.label },
                        { repeatMode == it },
                        { mode ->
                            if (mode != repeat.mode) {
                                repeat = repeat.selectMode(mode)
                                if (mode == RepeatMode.CUSTOM) {
                                    intervalDaysText = repeat.dayIntervalInput()
                                    intervalDaysTouched = false
                                }
                            }
                        },
                        compact = false,
                        horizontalContentPadding = Space.S,
                    )
                    when (repeatMode) {
                        RepeatMode.DAILY -> Unit
                        RepeatMode.WEEKLY -> WeekdayChoices(weekdays) { day ->
                            repeat = repeat.toggleWeekday(day)
                        }
                        RepeatMode.MONTHLY -> NumberChoices((1..31).toList(), monthDays, { it.toString() }, fixedColumns = 8) { day ->
                            repeat = repeat.toggleMonthDay(day)
                        }
                        RepeatMode.YEARLY -> {
                            NumberChoices((1..12).toList(), yearMonths, { "${it}月" }, fixedColumns = 6) { month ->
                                repeat = repeat.toggleYearMonth(month)
                            }
                            if (yearMonths.isNotEmpty()) {
                                Text("日期", fontSize = TypeScale.CAPTION, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                                NumberChoices((1..31).toList(), monthDays, { it.toString() }, fixedColumns = 8) { day ->
                                    repeat = repeat.toggleMonthDay(day)
                                }
                            }
                        }
                        RepeatMode.CUSTOM -> Column(verticalArrangement = Arrangement.spacedBy(Space.XS / 2)) {
                            repeat.intervalSummary()?.let { summary ->
                                Text(
                                    text = "当前规则：$summary",
                                    fontSize = TypeScale.CAPTION,
                                    lineHeight = TypeScale.CAPTION_LINE_HEIGHT,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedTextField(
                                value = intervalDaysText,
                                onValueChange = { input ->
                                    intervalDaysText = normalizeDayIntervalInput(input)
                                    intervalDaysTouched = true
                                    intervalDaysText.toIntOrNull()?.takeIf { it in 1..9999 }?.let {
                                        repeat = repeat.intervalDays(it)
                                    }
                                },
                                label = { Text("间隔天数") },
                                trailingIcon = { Text("天") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                TimeEditor(minute, second, now, onScrolling = { wheelScrolling("time", it) }) { m, s -> minute = m; second = s }
                DimensionScoreEditor(dimensions, values) { values = it }
            }
        },
        actions = {
            DialogActions(
                onDismiss = { if (!saving) onDismiss() },
                onConfirm = {
                    if (scrollingWheels.isEmpty()) onConfirm(title.trim(), repeat.value(), minute, second, values)
                },
                confirmEnabled = !saving && title.isNotBlank() && scrollingWheels.isEmpty() &&
                    (repeatMode != RepeatMode.WEEKLY || weekdays.isNotEmpty()) &&
                    (repeatMode != RepeatMode.MONTHLY || monthDays.isNotEmpty()) &&
                    (repeatMode != RepeatMode.YEARLY || yearMonths.isNotEmpty()) &&
                    (repeatMode != RepeatMode.CUSTOM || intervalDaysText.toIntOrNull()?.let { it in 1..9999 } == true ||
                        (!intervalDaysTouched && repeat.preservesOriginal)),
            )
        },
    )
}

@Composable
private fun WeekdayChoices(selected: Set<Int>, onToggle: (Int) -> Unit) {
    val labels = listOf("一", "二", "三", "四", "五", "六", "日")
    NumberChoices((1..7).toList(), selected, { labels[it - 1] }, fixedColumns = 7, onToggle = onToggle)
}

/** Fixed month/year choices keep their 8/6-column grids; unconstrained choices adapt to text size. */
@Composable
private fun NumberChoices(
    values: List<Int>,
    selected: Set<Int>,
    label: (Int) -> String,
    fixedColumns: Int? = null,
    onToggle: (Int) -> Unit,
) {
    EditorChoiceGrid(values, label, { it in selected }, onToggle, Role.Checkbox,
        fixedColumns = fixedColumns, shape = RectangleShape, fixedItemSpacing = Space.XS)
}
