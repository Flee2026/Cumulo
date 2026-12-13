package cumulo.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import cumulo.app.notify.NotifyActions
import cumulo.app.permission.AndroidPermissionGate
import cumulo.core.permission.GrantState
import cumulo.core.permission.PermissionKind
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.CumuloTheme

/**
 * 通知直达参数：点通知本体时带来的「这一天 + 这一刻」
 *
 * 只有通知会带它（`NotifyActions.openAppAction`），普通冷启动为 null
 * 日期用 `LocalDate` 而不是字符串：日程页的自然单位就是 `LocalDate`，
 * 在这里就解析完——解析失败（畸形 Intent）整条直达请求作废，而不是崩在页面上
 */
data class TimelineFocus(
    val date: java.time.LocalDate,
    val minute: Int,
)

class MainActivity : ComponentActivity() {

    /**
     * 当前这次直达请求
     *
     * 用 `mutableStateOf` 而不是直接读 Intent：`onNewIntent` 会改写它，
     * 而 Compose 需要观察到这次改写才会重新定位时间线
     */
    private var focus by mutableStateOf(readFocus(intent))

    /** Only the source is persisted; every restored preview is calculated again. */
    private val transfers by viewModels<DataTransferState>()
    private var pendingImportUri: Uri?
        get() = transfers.pendingImportUri
        set(value) { transfers.pendingImportUri = value }

    override fun onResume() {
        super.onResume()
        cumulo.app.boot.ReconcileScheduler.enqueue(this, cold = false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        focus = readFocus(intent)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        prefs.edit().remove("pending_import").apply()
        transfers.restore(prefs.getString(KEY_PENDING_IMPORT_URI, null)?.let(Uri::parse))
        val staging = ImportStaging(java.io.File(filesDir, "import-staging"), cumulo.data.MAX_IMPORT_BYTES)
        staging.cleanOrphans(pendingImportUri?.takeIf { it.scheme == "file" }?.path?.let { java.io.File(it) })
        val theme = transfers.theme(applicationContext)
        setContent {
            val systemDark = isSystemInDarkTheme()
            CumuloTheme(palette = theme.palette(systemDark), darkTheme = theme.state.isDark(systemDark)) {
                val baseDensity = LocalDensity.current
                var fontScale by rememberSaveable {
                    mutableFloatStateOf(prefs.getFloat(KEY_FONT_SCALE, 1f).coerceIn(.75f, 1.25f))
                }
                LaunchedEffect(Unit) {
                    cumulo.app.boot.ReconcileScheduler.enqueue(
                        applicationContext, cumulo.core.scheduling.ReconcileMode.REOPEN,
                    )
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        cumulo.app.notify.NotificationChannelRegistrar.ensureChannels(applicationContext)
                    }
                }

                var showRationale by rememberSaveable { mutableStateOf(false) }
                var showSettingsPrompt by rememberSaveable { mutableStateOf(false) }
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    val snapshot = AndroidPermissionGate.snapshot(
                        applicationContext,
                        AndroidPermissionGate.loadLog(applicationContext),
                        shouldShowRationale = { permission ->
                            shouldShowRequestPermissionRationale(permission)
                        },
                    )
                    val denied = snapshot.postNotifications as? GrantState.Denied
                    showRationale = !granted && denied != null &&
                        shouldShowRequestPermissionRationale(
                            AndroidPermissionGate.requestPostNotificationsPermissions().single(),
                        )
                    showSettingsPrompt = !granted && denied?.permanently == true
                }

                fun requestNotifications() {
                    AndroidPermissionGate.recordRequest(
                        applicationContext,
                        PermissionKind.POST_NOTIFICATIONS,
                    )
                    permissionLauncher.launch(
                        AndroidPermissionGate.requestPostNotificationsPermissions().single(),
                    )
                }

                LaunchedEffect(Unit) {
                    val snapshot = AndroidPermissionGate.snapshot(
                        applicationContext,
                        AndroidPermissionGate.loadLog(applicationContext),
                        shouldShowRationale = { permission ->
                            shouldShowRequestPermissionRationale(permission)
                        },
                    )
                    val requestCount = AndroidPermissionGate.loadLog(applicationContext)
                        .countOf(PermissionKind.POST_NOTIFICATIONS)
                    if (snapshot.postNotifications !is GrantState.Granted && requestCount == 0) {
                        requestNotifications()
                    }
                }

                if (showRationale) {
                    AlertDialog(
                        onDismissRequest = { showRationale = false },
                        title = { Text("开启通知提醒") },
                        text = { Text("允许通知后，应用可以按计划显示任务和习惯提醒") },
                        confirmButton = {
                            DialogActions(
                                onDismiss = { showRationale = false },
                                onConfirm = { showRationale = false; requestNotifications() },
                                confirmLabel = "继续", dismissLabel = "稍后",
                            )
                        },
                    )
                }
                if (showSettingsPrompt) {
                    AlertDialog(
                        onDismissRequest = { showSettingsPrompt = false },
                        title = { Text("通知权限已关闭") },
                        text = { Text("请在系统通知设置中允许 Cumulo 显示提醒") },
                        confirmButton = {
                            DialogActions(
                                onDismiss = { showSettingsPrompt = false },
                                onConfirm = {
                                    showSettingsPrompt = false
                                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                                    })
                                },
                                confirmLabel = "打开设置", dismissLabel = "稍后",
                            )
                        },
                    )
                }

                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * fontScale),
                ) {
                    CumuloApp(
                        pendingImportUri = pendingImportUri,
                        focusRequest = focus,
                        onFocusConsumed = { focus = null },
                        theme = theme,
                        fontScale = fontScale,
                        onFontScaleChange = { value ->
                            fontScale = value.coerceIn(.75f, 1.25f)
                            prefs.edit().putFloat(KEY_FONT_SCALE, fontScale).apply()
                        },
                        onImportFile = { uri ->
                            // New selections are private copies; restored document URIs remain readable below.
                            val previous = pendingImportUri
                            prefs.edit().putString(KEY_PENDING_IMPORT_URI, uri.toString()).apply()
                            pendingImportUri = uri
                            previous?.takeIf { it != uri && it.scheme == "file" }?.path?.let {
                                staging.remove(java.io.File(it))
                            }
                        },
                        onImportConsumed = {
                            val consumed = pendingImportUri
                            prefs.edit().remove(KEY_PENDING_IMPORT_URI).apply()
                            pendingImportUri = null
                            if (consumed?.scheme == "file") {
                                consumed.path?.let { staging.remove(java.io.File(it)) }
                            } else if (consumed != null) {
                                runCatching {
                                    contentResolver.releasePersistableUriPermission(
                                        consumed, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    /**
     * singleTop 下重复直达走这里而不是新建 Activity（见 manifest 的 launchMode）
     *
     * 必须 `setIntent`：不换掉旧 Intent 的话，下次因配置变更重建读到的还是
     * **上一次**的直达参数
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        focus = readFocus(intent)
    }

    /**
     * 从 Intent 读直达参数**读不出来就返回 null**——
     * 直达是"锦上添花"，不能因为一个畸形 Intent 让整个应用起不来
     */
    private fun readFocus(intent: Intent?): TimelineFocus? {
        val date = intent?.getStringExtra(NotifyActions.EXTRA_FOCUS_DATE) ?: return null
        val minute = intent.getIntExtra(NotifyActions.EXTRA_FOCUS_MINUTE, -1)
        if (minute < 0) return null
        val parsed = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: return null
        return TimelineFocus(parsed, minute.coerceIn(0, 24 * 60))
    }

    companion object {
        const val PREFS = "cumulo_ui"
        const val KEY_PENDING_IMPORT_URI = "pending_import_uri"
        const val KEY_FONT_SCALE = "font_scale_multiplier"
    }
}
