package cumulo.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cumulo.ui.theme.Radius

/** The single action slot keeps dismissal and confirmation at opposite edges on narrow screens. */
@Composable
fun DialogActions(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmLabel: String = "保存",
    dismissLabel: String = "取消",
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    destructive: Boolean = false,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val shape = RoundedCornerShape(Radius.BUTTON)
        val container = MaterialTheme.colorScheme.surfaceContainerHigh
        val buttonColors = ButtonDefaults.outlinedButtonColors(containerColor = container)
        OutlinedButton(onClick = onDismiss, enabled = dismissEnabled,
            shape = shape, colors = buttonColors) { Text(dismissLabel) }
        val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        OutlinedButton(onClick = onConfirm, enabled = confirmEnabled,
            shape = shape, colors = buttonColors,
            border = BorderStroke(1.dp, if (confirmEnabled) color else color.copy(alpha = .38f))) {
            Text(confirmLabel, color = if (confirmEnabled) color else color.copy(alpha = .38f))
        }
    }
}
