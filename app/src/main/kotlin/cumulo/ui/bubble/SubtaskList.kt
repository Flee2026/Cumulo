package cumulo.ui.bubble

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cumulo.ui.pages.ItemRow
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space

/** Subtasks become two columns only when their actual available width supports it. */
@Composable
fun SubtaskList(
    subtasks: List<ItemRow>,
    onToggle: (ItemRow) -> Unit,
    onEdit: (ItemRow) -> Unit,
    onDelete: (ItemRow) -> Unit,
    openKey: String?,
    onOpenChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (subtasks.isEmpty()) return
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= Size.SUBTASK_TWO_COLUMN_MIN) 2 else 1
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = Space.XS),
            verticalArrangement = Arrangement.spacedBy(Space.XS),
        ) {
            subtasks.chunked(columns).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.XS)) {
                    row.forEach { sub ->
                        BubbleSwipeRow(
                            rowKey = "subtask:${sub.item.id}",
                            openKey = openKey,
                            onOpenChange = onOpenChange,
                            onEdit = { onEdit(sub) },
                            onDelete = { onDelete(sub) },
                            onClick = { onToggle(sub) },
                            onLongClick = { onEdit(sub) },
                            accessibilityLabel = "子任务",
                            modifier = Modifier.weight(1f),
                        ) { contentModifier ->
                            BubbleCard(
                                timeLabel = null,
                                title = sub.item.title,
                                status = sub.displayStatus,
                                values = emptyMap(),
                                dimensions = emptyList(),
                                statusInteractive = false,
                                modifier = contentModifier,
                            )
                        }
                    }
                }
            }
        }
    }
}
