package cumulo.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cumulo.ui.theme.Radius
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.ceil

@Composable
internal fun YearHeatmap(
    completionByDate: Map<String, Int>,
    plannedByDate: Map<String, Int>,
    modifier: Modifier = Modifier,
) {
    val today = LocalDate.now()
    val colors = MaterialTheme.colorScheme
    val neutral = colors.surfaceContainerHighest
    val peak = Color(LocalAppPalette.current.semantic.success)
    val steps = List(5) { lerp(neutral, peak, it / 4f) }
    val overallRatio = remember(completionByDate, plannedByDate, today) {
        annualCompletionPercent(completionByDate, plannedByDate, today)
    }
    Column(
        modifier = modifier.padding(Space.L),
        verticalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            Text(
                text = overallRatio?.let { "$it%" } ?: "—",
                fontSize = TypeScale.CAPTION,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(end = Space.S).semantics {
                    contentDescription = overallRatio?.let { "年度完成率 $it%" } ?: "暂无年度完成率"
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "低",
                    fontSize = TypeScale.CAPTION,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(end = Space.S),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Space.XS)) {
                    for (color in steps) {
                        Box(
                            modifier = Modifier
                                .size(Space.S)
                                .background(color, RoundedCornerShape(Radius.SM / 2)),
                        )
                    }
                }
                Text(
                    text = "高",
                    fontSize = TypeScale.CAPTION,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = Space.S),
                )
            }
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val gap = 1.dp
            val cellSize = ((maxWidth - gap * (HEATMAP_COLUMNS - 1)) / HEATMAP_COLUMNS)
                .coerceAtLeast(1.dp)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (month in 1..12) {
                        Box(
                            modifier = Modifier.width(cellSize * 2 + gap)
                                .height(cumulo.ui.theme.textLineHeight(TypeScale.CAPTION, TypeScale.CAPTION_LINE_HEIGHT)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(month.toString(), fontSize = TypeScale.CAPTION, color = colors.onSurfaceVariant)
                        }
                    }
                }
                for (row in 0 until HEATMAP_ROWS) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        for (column in 0 until HEATMAP_COLUMNS) {
                            val date = heatmapDateAt(today.year, column, row)
                            if (date == null) {
                                Box(Modifier.size(cellSize))
                                continue
                            }
                            val key = date.toString()
                            val planned = plannedByDate[key] ?: 0
                            val done = completionByDate[key] ?: 0
                            val future = date.isAfter(today)
                            val step = if (planned > 0 && !future) {
                                ceil((done.toFloat() / planned).coerceIn(0f, 1f) * 4).toInt()
                            } else 0
                            Box(
                                modifier = Modifier
                                    .size(cellSize)
                                    .background(steps[step], RoundedCornerShape(Radius.SM / 2))
                                    .semantics {
                                        contentDescription = when {
                                            future -> "$date，尚未开始"
                                            planned <= 0 -> "$date，无计划任务"
                                            else -> "$date，已完成 $done 项，共 $planned 项"
                                        }
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun annualCompletionPercent(
    completionByDate: Map<String, Int>,
    plannedByDate: Map<String, Int>,
    today: LocalDate,
): Int? {
    var plannedTotal = 0L
    var doneTotal = 0L
    var date = today.withDayOfYear(1)
    while (!date.isAfter(today)) {
        val key = date.toString()
        val planned = (plannedByDate[key] ?: 0).coerceAtLeast(0)
        plannedTotal += planned
        doneTotal += (completionByDate[key] ?: 0).coerceIn(0, planned)
        date = date.plusDays(1)
    }
    return if (plannedTotal == 0L) null else (doneTotal * 100 / plannedTotal).toInt()
}

internal const val HEATMAP_COLUMNS = 24
internal const val HEATMAP_ROWS = 16

internal fun heatmapDateAt(year: Int, column: Int, row: Int): LocalDate? {
    require(column in 0 until HEATMAP_COLUMNS && row in 0 until HEATMAP_ROWS)
    val month = column / 2 + 1
    val day = if (column % 2 == 0) row + 1 else row + 17
    return if (day <= YearMonth.of(year, month).lengthOfMonth()) LocalDate.of(year, month, day) else null
}
