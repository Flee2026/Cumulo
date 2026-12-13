package cumulo.ui.bubble

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.Space

/**
 * 添加子任务：只问标题。
 *
 * 子任务没有日期、时刻与维度——它只是父任务下面的一步。
 * 给这些字段会让"子任务"和"另一条日程"变成同一种东西。
 */
@Composable
fun AddSubtaskDialog(
    parentTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加子任务") },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { onConfirm(input.trim()) },
                confirmEnabled = input.isNotBlank(),
            )
        },
        // parentTitle 只在语义上归属这个弹窗；标题保持动作名，避免长标题撑爆。
        text = {
            Column {
                Text(
                    text = "「$parentTitle」",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("子任务名称") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Space.S),
                )
            }
        },
    )
}
