package cumulo.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cumulo.ui.theme.ThemeCustomization
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Confirmed operations and their pending source survive Activity recreation together. */
class DataTransferState : ViewModel() {
    var pendingImportUri by mutableStateOf<Uri?>(null)
    var running by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    private var restored = false
    private var customization: ThemeCustomization? = null

    fun restore(source: Uri?) {
        if (!restored) { pendingImportUri = source; restored = true }
    }

    fun theme(context: Context): ThemeCustomization = customization ?: ThemeCustomization(context.applicationContext)
        .also { customization = it }

    fun run(operation: suspend () -> String?) {
        if (running) return
        running = true
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                try { message = operation() }
                catch (_: Exception) { message = "操作未完成，请稍后重试" }
                finally { running = false }
            }
        }
    }
}
