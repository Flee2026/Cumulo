package cumulo.ui.bubble

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

/** Only the task/habit editors need the compact content-to-actions gap. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorDialog(
    title: String,
    onDismiss: () -> Unit,
    actions: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    cumulo.ui.components.BoundedDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = androidx.compose.ui.unit.Dp(0f),
        ) {
            Column(Modifier.padding(Space.XL)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontSize = TypeScale.SECTION,
                    color = AlertDialogDefaults.titleContentColor,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Space.L))
                ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(color = AlertDialogDefaults.textContentColor)) {
                    Column(
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    ) {
                        content()
                    }
                }
                Spacer(Modifier.height(Space.S))
                actions()
            }
        }
    }
}
