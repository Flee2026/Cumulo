package cumulo.ui.pages

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.cumulo.mobile.R
import cumulo.core.plan.PlanAlign
import cumulo.core.plan.PlanTable
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.BorderWidth
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

@Composable
fun PlanTableView(table: PlanTable, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cellWidth = planCellWidth(maxWidth, table.columns.size)
        val tableWidth = cellWidth * table.columns.size.toFloat()
        val hPad = planCellPadding(table.columns.size)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            Column(modifier = Modifier.width(tableWidth)) {
                Row {
                    table.columns.forEachIndexed { c, name ->
                        PlanReadCell(
                            text = name,
                            header = true,
                            align = table.alignments[c],
                            width = cellWidth,
                            horizontalPadding = hPad,
                        )
                    }
                }
                for (row in table.rows) {
                    Row {
                        row.forEachIndexed { c, cell ->
                            PlanReadCell(
                                text = cell,
                                header = false,
                                align = table.alignments[c],
                                width = cellWidth,
                                horizontalPadding = hPad,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanReadCell(
    text: String,
    header: Boolean,
    align: PlanAlign,
    width: Dp,
    horizontalPadding: Dp,
) {
    Text(
        text = text.ifBlank { " " },
        fontSize = TypeScale.CAPTION,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = align.textAlign(),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .width(width)
            .heightIn(min = Size.PLAN_ROW_MIN)
            .background(
                MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            .border(
                BorderWidth.THIN,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                RoundedCornerShape(Radius.NONE),
            )
            .padding(horizontal = horizontalPadding, vertical = Space.XS),
    )
}

private fun planCellWidth(available: Dp, columns: Int): Dp =
    maxOf(Size.PLAN_CELL_MIN, available / columns.toFloat())

private fun planCellPadding(columns: Int): Dp = when {
    columns <= 4 -> Space.M
    columns <= 8 -> Space.S
    else -> Space.XS
}

private fun PlanAlign.textAlign(): TextAlign = when (this) {
    PlanAlign.START -> TextAlign.Start
    PlanAlign.CENTER -> TextAlign.Center
    PlanAlign.END -> TextAlign.End
}

private enum class PlanEditMode { NONE, ADD, DELETE }

@Composable
fun PlanTableEditorDialog(
    initial: PlanTable,
    onDismiss: () -> Unit,
    onConfirm: (PlanTable) -> Unit,
) {
    var table by rememberSaveable(initial, stateSaver = Saver<PlanTable, String>(save = { it.encode() }, restore = { PlanTable.decode(it) })) { mutableStateOf(initial) }
    var mode by rememberSaveable { mutableStateOf(PlanEditMode.NONE) }
    cumulo.ui.components.BoundedDialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.9f),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(Radius.MD),
        ) {
            Column(modifier = Modifier.padding(Space.L)) {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    val trailingWidth =
                        if (mode == PlanEditMode.NONE) 0.dp else Size.PLAN_ROW_MIN
                    val cellWidth = planCellWidth(maxWidth - trailingWidth, table.columns.size)
                    val tableWidth = cellWidth * table.columns.size.toFloat()
                    val hPad = planCellPadding(table.columns.size)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Box(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        ) {
                            Column(modifier = Modifier.width(tableWidth + trailingWidth)) {
                                Row {
                                    table.columns.forEachIndexed { c, name ->
                                        Box(modifier = Modifier.width(cellWidth)) {
                                            EditablePlanCell(
                                                text = name,
                                                header = true,
                                                align = table.alignments[c],
                                                horizontalPadding = hPad,
                                                onChange = {
                                                    table = table.withColumnName(c, it)
                                                },
                                            )
                                        }
                                    }
                                    if (mode != PlanEditMode.NONE) {
                                        Box(Modifier.width(trailingWidth))
                                    }
                                }
                                table.rows.forEachIndexed { r, cells ->
                                    Row {
                                        cells.forEachIndexed { c, cell ->
                                            Box(modifier = Modifier.width(cellWidth)) {
                                                EditablePlanCell(
                                                    text = cell,
                                                    header = false,
                                                    align = table.alignments[c],
                                                    horizontalPadding = hPad,
                                                    onChange = {
                                                        table = table.withCell(r, c, it)
                                                    },
                                                )
                                            }
                                        }
                                        if (mode != PlanEditMode.NONE) {
                                            Box(
                                                modifier = Modifier
                                                    .width(Size.PLAN_ROW_MIN)
                                                    .heightIn(min = Size.PLAN_ROW_MIN),
                                                contentAlignment = Alignment.TopStart,
                                            ) {
                                                PlanEdgeButton(
                                                    adding = mode == PlanEditMode.ADD,
                                                    label = if (mode == PlanEditMode.ADD) "在此行后添加行" else "删除行",
                                                    enabled = mode == PlanEditMode.ADD || table.rows.size > 1,
                                                    onClick = {
                                                        table = if (mode == PlanEditMode.ADD) table.insertRowAfter(r)
                                                        else table.removeRow(r)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                if (mode != PlanEditMode.NONE) {
                                    Row {
                                        table.columns.forEachIndexed { c, _ ->
                                            Box(
                                                modifier = Modifier
                                                    .width(cellWidth)
                                                    .heightIn(min = Size.PLAN_ROW_MIN),
                                                contentAlignment = Alignment.TopEnd,
                                            ) {
                                                PlanEdgeButton(
                                                    adding = mode == PlanEditMode.ADD,
                                                    label = if (mode == PlanEditMode.ADD) "在此列后添加列" else "删除列",
                                                    enabled = mode == PlanEditMode.ADD || table.columns.size > 1,
                                                    onClick = {
                                                        table = if (mode == PlanEditMode.ADD) table.insertColumnAfter(c)
                                                        else table.removeColumn(c)
                                                    },
                                                )
                                            }
                                        }
                                        Box(Modifier.width(trailingWidth))
                                    }
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        mode = if (mode == PlanEditMode.ADD) PlanEditMode.NONE
                        else PlanEditMode.ADD
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = "添加行列",
                            tint = if (mode == PlanEditMode.ADD) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(onClick = {
                        mode = if (mode == PlanEditMode.DELETE) PlanEditMode.NONE
                        else PlanEditMode.DELETE
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_trash),
                            contentDescription = "删除行列",
                            tint = if (mode == PlanEditMode.DELETE) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                DialogActions(onDismiss = onDismiss, onConfirm = { onConfirm(table) })
            }
        }
    }
}

@Composable
private fun EditablePlanCell(
    text: String,
    header: Boolean,
    align: PlanAlign,
    horizontalPadding: Dp,
    onChange: (String) -> Unit,
) {
    BasicTextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        textStyle = TextStyle(
            fontSize = TypeScale.CAPTION,
            color = if (header) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = align.textAlign(),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Size.PLAN_ROW_MIN)
            .background(
                if (header) MaterialTheme.colorScheme.surfaceContainerHigh
                else Color.Transparent,
            )
            .border(
                BorderWidth.THIN,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                RoundedCornerShape(Radius.NONE),
            )
            .padding(horizontal = horizontalPadding, vertical = Space.XS),
    )
}

@Composable
private fun PlanEdgeButton(
    adding: Boolean,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(Size.PLAN_ROW_MIN)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(if (adding) R.drawable.ic_add else R.drawable.ic_remove),
            contentDescription = label,
            tint = when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                adding -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.error
            },
        )
    }
}

@Composable
fun PlanTableTextDialog(
    title: String,
    initial: PlanTable,
    onDismiss: () -> Unit,
    onConfirm: (PlanTable) -> Unit,
) {
    val context = LocalContext.current
    var text by rememberSaveable(initial) { mutableStateOf(initial.toMarkdown()) }
    val parsed = remember(text) { PlanTable.parseMarkdown(text) }
    cumulo.ui.components.BoundedDialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.95f),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(Radius.MD),
        ) {
            Column(
                modifier = Modifier.padding(Space.L),
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        fontSize = TypeScale.SECTION,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("计划表", text))
                    }) { Text("复制") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Markdown 表格") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = TypeScale.CAPTION,
                    ),
                    isError = parsed == null,
                    minLines = 8,
                    maxLines = 18,
                    supportingText = {
                        Text(
                            if (parsed == null) {
                                "请输入以 | 分隔的表头"
                            } else {
                                "${parsed.columns.size} 列 × ${parsed.rows.size} 行"
                            },
                        )
                    },
                )
                DialogActions(
                    onDismiss = onDismiss,
                    onConfirm = { parsed?.let(onConfirm) },
                    confirmEnabled = parsed != null,
                )
            }
        }
    }
}
