package cumulo.ui.bubble

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import app.cumulo.mobile.R
import cumulo.core.model.Dimension
import cumulo.core.rules.Constants
import cumulo.core.rules.DimensionValue
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.Size
import cumulo.ui.theme.Radius
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
fun BubbleEditorDialog(
    dimensions: List<Dimension>,
    isEdit: Boolean = false,
    initialMinute: Int?,
    initialSecond: Int? = null,
    initialTitle: String = "",
    initialValues: Map<String, Double> = emptyMap(),
    confirmLabel: String = "保存",
    saving: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String, Int?, Int?, Map<String, Double>) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    val now = remember { java.time.LocalTime.now() }
    var minute by rememberSaveable(initialMinute, initialTitle) {
        mutableStateOf(initialMinute ?: if (initialTitle.isBlank()) now.hour * Constants.MINUTE_PER_HOUR + now.minute else null)
    }
    var second by rememberSaveable(initialSecond, initialTitle) {
        mutableStateOf(initialSecond ?: if (initialTitle.isBlank()) now.second else null)
    }
    var values by rememberSaveable(initialValues) { mutableStateOf(initialValues.filterValues { it != 0.0 }.toMap()) }
    var timeScrolling by remember { mutableStateOf(false) }
    EditorDialog(
        onDismiss = { if (!saving) onDismiss() },
        title = if (isEdit) "编辑任务" else "新建任务",
        content = {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                EditorSection("任务") {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("任务名称") },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TimeEditor(minute, second, now, onScrolling = { timeScrolling = it }) { m, s -> minute = m; second = s }
                DimensionScoreEditor(dimensions, values) { values = it }
            }
        },
        actions = {
            DialogActions(
                onDismiss = { if (!saving) onDismiss() },
                onConfirm = {
                    if (!timeScrolling) onConfirm(title.trim(), minute, if (minute == null) null else second ?: 0, values)
                },
                confirmLabel = confirmLabel,
                confirmEnabled = title.isNotBlank() && !timeScrolling && !saving,
                dismissEnabled = !saving,
            )
        },
    )
}

@Composable
fun DimensionStarRating(dimension: Dimension, stars: Int, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().semantics { stateDescription = "${dimension.name} $stars 星" },
        horizontalArrangement = Arrangement.Center,
    ) {
        (1..DimensionValue.MAX_STARS).forEach { star ->
            Box(
                modifier = Modifier.size(Size.STAR_SIZE)
                    .semantics { selected = stars == star }
                    .clickable(role = Role.RadioButton) { onChange(if (stars == star) 0 else star) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_star_filled),
                    contentDescription = "${dimension.name} $star 星",
                    tint = if (star <= stars) androidx.compose.ui.graphics.Color(cumulo.ui.theme.LocalAppPalette.current.selectionColor)
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Size.STAR_ICON),
                )
            }
        }
    }
}

@Composable
fun MinuteWheelPicker(
    minute: Int?,
    second: Int?,
    onChange: (Int?, Int?) -> Unit,
    modifier: Modifier = Modifier,
    onScrolling: (Boolean) -> Unit = {},
) {
    val now = remember { java.time.LocalTime.now() }
    val currentMinute = minute ?: now.hour * Constants.MINUTE_PER_HOUR + now.minute
    val currentSecond = second ?: if (minute == null) now.second else 0
    // The shared state is updated synchronously by every wheel callback. Re-keying
    // also accepts an external time change instead of retaining an old local draft.
    var draft by remember(currentMinute, currentSecond) {
        mutableStateOf(TimeWheelDraft(currentMinute, currentSecond))
    }
    fun pick(update: (TimeWheelDraft) -> TimeWheelDraft) {
        val next = update(draft)
        draft = next
        onChange(next.minute, next.second)
    }
    var scrollingWheels by remember { mutableStateOf(emptySet<String>()) }
    fun wheelScrolling(key: String, scrolling: Boolean) {
        scrollingWheels = if (scrolling) scrollingWheels + key else scrollingWheels - key
        onScrolling(scrollingWheels.isNotEmpty())
    }
    Column(
        modifier = modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radius.BUTTON)),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = Space.XS)) {
            listOf("时", "分", "秒").forEach { label ->
                Text(label, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = TypeScale.CAPTION, lineHeight = TypeScale.CAPTION_LINE_HEIGHT)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.fillMaxWidth().height(numberWheelRowHeight() * 3)) {
            Box(Modifier.align(Alignment.Center).fillMaxWidth().height(numberWheelRowHeight())
                .background(Color(LocalAppPalette.current.selectionColor)))
            Row(Modifier.fillMaxWidth()) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NumberWheelColumn("hour", 24, draft.hour, { value -> pick { it.withHour(value) } }, Modifier.weight(1f),
                        cyclic = true, twoDigits = true, showLabel = false, showSelectionFrame = false,
                        onScrolling = { wheelScrolling("hour", it) })
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NumberWheelColumn("minute", 60, draft.minutePart, { value -> pick { it.withMinute(value) } }, Modifier.weight(1f),
                        cyclic = true, twoDigits = true, showLabel = false, showSelectionFrame = false,
                        onScrolling = { wheelScrolling("minute", it) })
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NumberWheelColumn("second", 60, draft.second, { value -> pick { it.withSecond(value) } }, Modifier.weight(1f),
                        cyclic = true, twoDigits = true, showLabel = false, showSelectionFrame = false,
                        onScrolling = { wheelScrolling("second", it) })
                }
            }
            WheelColumnDividers(Modifier.fillMaxSize())
        }
    }
}

