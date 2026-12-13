package cumulo.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cumulo.core.model.Dimension
import cumulo.core.plan.PlanTable
import cumulo.core.rules.Constants
import cumulo.core.rules.DimensionValue
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.Space

@Composable
internal fun RenameDimensionDialog(
    dim: Dimension,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(dim.key) { mutableStateOf(dim.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("维度名称") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { onConfirm(text.trim()) },
                confirmEnabled = text.isNotBlank(),
            )
        },
    )
}

@Composable
internal fun DimensionProgressDialog(
    level: Int,
    progress: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var text by remember(level, progress) {
        mutableStateOf(progress.coerceIn(0, 99).toString())
    }
    val value = text.toIntOrNull()
    val valid = value != null && value in 0..99 &&
        DimensionValue.totalStarsFor(level, value) <= Constants.DIMENSION_TOTAL_MAX
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("等级进度") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { input -> text = input.filter { it.isDigit() } },
                label = { Text("进度（%）") },
                singleLine = true,
                isError = text.isNotEmpty() && !valid,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { value?.let(onConfirm) },
                confirmEnabled = valid,
            )
        },
    )
}

@Composable
internal fun DimensionLevelDialog(
    level: Int,
    progress: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var text by remember(level, progress) { mutableStateOf(level.toString()) }
    val value = text.toIntOrNull()
    val valid = value != null && value >= 1 &&
        DimensionValue.totalStarsFor(value, progress) <= Constants.DIMENSION_TOTAL_MAX
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("维度等级") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { input -> text = input.filter { it.isDigit() } },
                label = { Text("等级") },
                singleLine = true,
                isError = text.isNotEmpty() && !valid,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { value?.let(onConfirm) },
                confirmEnabled = valid,
            )
        },
    )
}

@Composable
internal fun AddDimensionDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建维度") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { onConfirm(name.trim()) },
                confirmEnabled = name.isNotBlank(),
            )
        },
    )
}

@Composable
internal fun NewPlanEntryDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, PlanTable?) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var paste by rememberSaveable { mutableStateOf("") }
    val pasted = paste.trim()
    val parsed = remember(paste) {
        if (pasted.isEmpty()) null else PlanTable.parseMarkdown(paste)
    }
    val invalid = pasted.isNotEmpty() && parsed == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建计划表") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("计划表名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = paste,
                    onValueChange = { paste = it },
                    label = { Text("Markdown 表格（可选）") },
                    isError = invalid,
                    supportingText = {
                        Text(
                            when {
                                invalid -> "请输入以 | 分隔的表头"
                                parsed != null -> "${parsed.columns.size} 列 × ${parsed.rows.size} 行"
                                else -> "留空创建 2 × 2 表格"
                            },
                        )
                    },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { onConfirm(title.trim(), parsed) },
                confirmEnabled = title.isNotBlank() && !invalid,
            )
        },
    )
}
