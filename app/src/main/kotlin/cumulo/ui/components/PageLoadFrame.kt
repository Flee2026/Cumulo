package cumulo.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cumulo.ui.Destination
import cumulo.ui.pages.CumuloUiState
import cumulo.ui.theme.Space

/** Empty page copy is rendered only after a successful load; failed refreshes keep content. */
@Composable
internal fun PageLoadFrame(
    ui: CumuloUiState,
    destination: Destination,
    modifier: Modifier,
    onRetry: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val ready = destination in ui.loaded || destination == Destination.SETTINGS
    Column(modifier.fillMaxSize()) {
        if (ready) {
            if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.loadError?.let { message ->
                TextButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("$message  点击重试") }
            }
            content(Modifier.fillMaxWidth().weight(1f))
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(Modifier.padding(Space.L), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.S)) {
                    if (ui.loadError == null) {
                        CircularProgressIndicator()
                        Text("正在加载…")
                    } else {
                        Text(ui.loadError)
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                }
            }
        }
    }
}
