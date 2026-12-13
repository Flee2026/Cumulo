package cumulo.ui

import android.net.Uri
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cumulo.app.AppGraph
import app.cumulo.mobile.R
import cumulo.data.ExportFormat
import cumulo.data.ImportResult
import cumulo.data.ImportStage
import cumulo.data.ImportPlan
import cumulo.data.MarkdownIo
import cumulo.ui.bubble.BubbleEditorDialog
import cumulo.ui.pages.HabitEditorDialog
import cumulo.ui.pages.HabitPage
import cumulo.ui.pages.PageState
import cumulo.ui.pages.PlanPage
import cumulo.ui.pages.SchedulePage
import cumulo.ui.pages.TimelineFilter
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.controlBorderOn
import cumulo.ui.theme.LocalAppPalette
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import java.io.File
import cumulo.ui.pages.SettingsPage
import cumulo.ui.pages.createBubble
import cumulo.ui.pages.createHabit
import cumulo.ui.pages.repeatOf
import cumulo.ui.pages.scheduledTimeOf
import cumulo.ui.pages.updateBubble
import cumulo.ui.pages.updateHabit
import cumulo.ui.shell.AppShell
import cumulo.ui.theme.ThemeCustomization
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale

/** 一个时间戳决定文件名；Markdown 与 JSON 用同一个基名规则 */
private fun exportFileName(format: ExportFormat): String {
    val stamp = java.time.LocalDateTime.now()
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
    val ext = if (format == ExportFormat.JSON) "json" else "md"
    return "cumulo-$stamp.$ext"
}

private fun importSummaryText(summary: MarkdownIo.DryRun): String = buildString {
    appendLine("维度：新增 ${summary.newDimensions}，更新 ${summary.updatedDimensions}")
    append("条目：新增 ${summary.newItems}，更新 ${summary.updatedItems}")
    if (summary.problems.isNotEmpty()) {
        appendLine()
        appendLine()
        appendLine("注意事项")
        summary.problems.forEach { appendLine("· ${importDetailText(it)}") }
    }
}

private fun importDetailText(detail: String): String =
    cumulo.core.md.Md.Section.entries.fold(detail) { text, section ->
        text.replace(section.fileName, section.title)
    }.replace("：key ", "：标识 ")

private fun importFailureText(failure: ImportResult.Failure): String {
    val message = when (failure.stage) {
        ImportStage.READ -> "无法读取文件请重新选择"
        ImportStage.PARSE -> "文件格式有误，未导入数据"
        ImportStage.EMPTY -> "文件中没有可导入的内容"
        ImportStage.BACKUP -> "无法创建备份，导入已停止"
        ImportStage.APPLY -> "导入未完成，已回滚本次更改"
    }
    val detail = failure.detail
    return if (failure.stage == ImportStage.PARSE && !detail.isNullOrBlank()) {
        "$message\n\n${importDetailText(detail)}"
    } else message
}

/** Seeds the shared task/habit editor; a non-null editingId updates the existing item. */
private data class EditorSeed(
    val editingId: String?,
    val minute: Int?,
    val second: Int? = null,
    val title: String = "",
    val values: Map<String, Double> = emptyMap(),
    /** 习惯编辑器的重复规则；只在编辑习惯时非空 */
    val repeat: cumulo.core.scheduling.RepeatSpec? = null,
) : java.io.Serializable

/** Owns navigation, shared editors, notifications, and import/export flows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CumuloApp(
    pendingImportUri: Uri? = null,
    focusRequest: TimelineFocus? = null,
    onFocusConsumed: () -> Unit = {},
    theme: ThemeCustomization,
    fontScale: Float = 1f,
    onFontScaleChange: (Float) -> Unit = {},
    onImportFile: ((Uri) -> Unit)? = null,
    onImportConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val container = remember(context) { AppGraph.container(context) }
    val state: PageState = viewModel(factory = PageState.Factory(context, container))
    val ui = state.observe()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val transfers: DataTransferState = viewModel()
    val snackbarHostState = remember { SnackbarHostState() }
    val pageStateHolder = rememberSaveableStateHolder()
    var dest by rememberSaveable { mutableStateOf(Destination.DEFAULT) }
    var settingsSection by rememberSaveable { mutableStateOf<cumulo.ui.pages.SettingsSection?>(null) }
    var initialLoad by remember { mutableStateOf(true) }
    LaunchedEffect(dest, settingsSection) {
        val trashVisible = dest == Destination.SETTINGS &&
            settingsSection == cumulo.ui.pages.SettingsSection.TRASH
        state.activate(dest, trashVisible, cleanExpiredTrash = initialLoad || trashVisible)
        initialLoad = false
    }
    var observedDate by remember { mutableStateOf(LocalDate.now()) }
    var clockRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_TIME_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
                    clockRevision++
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    LaunchedEffect(state, lifecycle, clockRevision) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val resumedDate = LocalDate.now()
            if (resumedDate != observedDate) {
                state.followLocalDateChange(observedDate, resumedDate)
                observedDate = resumedDate
                state.reload()
            }
            while (true) {
                val zone = ZoneId.systemDefault()
                delay(millisUntilNextLocalDate(Instant.now(), zone))
                val currentDate = LocalDate.now(zone)
                if (currentDate != observedDate) {
                    state.followLocalDateChange(observedDate, currentDate)
                    observedDate = currentDate
                    state.reload()
                }
            }
        }
    }
    LaunchedEffect(ui.operationError) {
        val message = ui.operationError ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        state.dismissOperationError()
    }
    // 通知直达：先切到日程页（事项所在的那一页），再交给 SchedulePage 定位
    LaunchedEffect(focusRequest) {
        if (focusRequest != null && dest != Destination.SCHEDULE) dest = Destination.SCHEDULE
    }

    // 系统返回与顶栏箭头同义：子页 → 根；回收站 → 数据
    BackHandler(enabled = dest == Destination.SETTINGS && settingsSection != null) {
        settingsSection = if (settingsSection == cumulo.ui.pages.SettingsSection.TRASH) {
            cumulo.ui.pages.SettingsSection.DATA
        } else {
            null
        }
    }

    // 提醒与静音随本地修改同步，导入或重置后重新读取
    var notificationsEnabled by remember { mutableStateOf(true) }
    var muted by remember { mutableStateOf(false) }
    LaunchedEffect(transfers.running) {
        if (transfers.running) return@LaunchedEffect
        val settings = state.loadSettings()
        notificationsEnabled = settings.first
        muted = settings.second
    }

    val dataOperationRunning = transfers.running
    var dataMessage by transfers::message

    fun runDataOperation(operation: suspend () -> String?) = transfers.run(operation)

    suspend fun finishDataChange(completed: String, resetTheme: Boolean = false): String? {
        val pending = mutableListOf<String>()
        if (resetTheme && runCatching { theme.resetAll() }.isFailure) pending += "主题待恢复"
        val settings = runCatching { state.loadSettings() }
        settings.onSuccess { (enabled, silent) ->
            notificationsEnabled = enabled
            muted = silent
        }.onFailure { pending += "通知设置待刷新" }
        val channels = withContext(Dispatchers.IO) {
            runCatching {
                cumulo.app.notify.NotificationChannelRegistrar.ensureChannels(context.applicationContext)
            }
        }
        if (runCatching { state.reload() }.isFailure) pending += "界面待刷新"
        val reconcile = runCatching {
            cumulo.app.boot.ReconcileScheduler.enqueue(context.applicationContext, cold = false)
        }
        if (channels.isFailure || reconcile.isFailure) pending += "提醒待恢复"
        return pending.takeIf { it.isNotEmpty() }
            ?.joinToString("；", prefix = "$completed，", postfix = "请重新打开应用")
    }

    var bubbleSeed by rememberSaveable { mutableStateOf<EditorSeed?>(null) }
    var habitSeed by rememberSaveable { mutableStateOf<EditorSeed?>(null) }
    var calendarExpanded by rememberSaveable { mutableStateOf(false) }
    var scheduleFilter by rememberSaveable { mutableStateOf(TimelineFilter.ALL) }
    var showScheduleFilter by remember { mutableStateOf(false) }

    // ── 导出 / 导入 ──────────────────────────────────────────────────
    var exportFormat by rememberSaveable { mutableStateOf(ExportFormat.MARKDOWN) }
    var showExportChoice by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val format = exportFormat
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    state.exportTo(uri, format)
                }.getOrDefault(false)
            }
            if (!ok) exportError = "导出失败，请更换位置后重试"
        }
    }
    val importStaging = remember(context) { ImportStaging(File(context.filesDir, "import-staging"), cumulo.data.MAX_IMPORT_BYTES) }
    var importPreparing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    fun prepareImport(uri: Uri) {
        if (importPreparing || pendingImportUri != null || onImportFile == null) return
        importPreparing = true
        scope.launch {
            try {
                stageImport(importStaging, {
                    context.contentResolver.openInputStream(uri) ?: error("无法读取文件，请重新选择")
                }) { staged -> onImportFile(Uri.fromFile(staged)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                importError = failure.message?.takeIf { it.contains("32 MiB") }
                    ?: "无法读取文件，请重新选择"
            } finally {
                importPreparing = false
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) prepareImport(uri)
    }
    fun chooseImport() {
        if (importPreparing || pendingImportUri != null) return
        runCatching { importLauncher.launch("*/*") }
            .onFailure { importError = "没有可用的文件选择器" }
    }

    // Previews are rebuilt from the source, including after process recreation.
    var importPreview by remember(pendingImportUri) {
        mutableStateOf<ImportResult<ImportPlan>?>(null)
    }
    LaunchedEffect(pendingImportUri) {
        val uri = pendingImportUri ?: return@LaunchedEffect
        importPreview = withContext(Dispatchers.IO) {
            state.previewImport(uri)
        }
    }
    if (pendingImportUri != null) {
        val preview = importPreview
        AlertDialog(
            onDismissRequest = { if (!dataOperationRunning) onImportConsumed() },
            title = { Text(if (preview is ImportResult.Failure) "无法导入" else "导入预览") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Space.M),
                ) {
                    when (preview) {
                        null -> Text("正在读取文件…", fontSize = TypeScale.BODY)
                        is ImportResult.Failure -> Text(importFailureText(preview), fontSize = TypeScale.BODY)
                        is ImportResult.Success -> {
                            Text(importSummaryText(preview.value.summary), fontSize = TypeScale.BODY)
                            Text(
                                "相同标识的维度将更新；同类同名条目按顺序匹配，不足时新增导入前会自动备份",
                                fontSize = TypeScale.CAPTION,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (preview is ImportResult.Failure) {
                    OutlinedButton(onClick = onImportConsumed, colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    )) { Text("关闭") }
                } else {
                    DialogActions(
                        onDismiss = onImportConsumed,
                        confirmLabel = if (dataOperationRunning) "正在导入…" else "导入",
                        confirmEnabled = preview is ImportResult.Success && !dataOperationRunning,
                        dismissEnabled = !dataOperationRunning,
                        onConfirm = {
                            if (preview is ImportResult.Success) runDataOperation {
                                val result = withContext(Dispatchers.IO) { state.importPlan(preview.value) }
                                when (result) {
                                    is ImportResult.Failure -> importFailureText(result)
                                    is ImportResult.Success -> {
                                        onImportConsumed()
                                        val receipt = result.value
                                        val pending = finishDataChange("已导入")
                                        if (receipt.summary.problems.isEmpty()) pending else {
                                            listOfNotNull("导入完成\n\n" + importSummaryText(receipt.summary) +
                                                "\n\n导入前已自动备份", pending).joinToString("\n\n")
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            },
        )
    }

    AppShell(
        title = if (dest == Destination.SETTINGS && settingsSection != null) {
            settingsSection!!.label
        } else {
            dest.label
        },
        current = dest,
        onSelectDestination = {
            dest = it
            // 换一级目的地时退出设置子页：底栏不是"设置内部的返回键"
            if (it != Destination.SETTINGS) settingsSection = null
        },
        onBack = if (settingsSection != null) {
            {
                // 回收站属于「数据」的下一层，返回先回数据；其余回根列表
                settingsSection = if (settingsSection == cumulo.ui.pages.SettingsSection.TRASH) {
                    cumulo.ui.pages.SettingsSection.DATA
                } else {
                    null
                }
            }
        } else {
            null
        },
        onCreate = when (dest) {
            Destination.SCHEDULE -> {
                { bubbleSeed = EditorSeed(editingId = null, minute = null) }
            }
            Destination.HABIT -> {
                { habitSeed = EditorSeed(editingId = null, minute = null) }
            }
            else -> null
        },
        createLabel = when (dest) {
            Destination.SCHEDULE -> "新建任务"
            Destination.HABIT -> "新建习惯"
            else -> ""
        },
        extraAction = if (dest == Destination.SCHEDULE) {
            {
                val palette = LocalAppPalette.current
                Box {
                    IconButton(onClick = { showScheduleFilter = !showScheduleFilter }) {
                        Icon(painterResource(R.drawable.ic_filter), "筛选任务",
                            tint = Color(if (scheduleFilter == TimelineFilter.ALL) palette.onChrome
                                else cumulo.ui.theme.ensureContrast(palette.primary, palette.chrome)))
                    }
                }
            }
        } else null,
        topBarContent = if (dest == Destination.SCHEDULE && showScheduleFilter) {
            {
                val palette = LocalAppPalette.current
                Row(
                    Modifier.fillMaxWidth().background(Color(palette.chrome)),
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    TimelineFilter.entries.forEach { filter ->
                        val active = scheduleFilter == filter
                        OutlinedButton(
                            onClick = { scheduleFilter = filter },
                            modifier = Modifier.weight(1f),
                            shape = RectangleShape,
                            border = BorderStroke(1.dp, Color.White),
                            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                                containerColor = Color(if (active) palette.selectionColor else palette.chrome),
                                contentColor = Color(if (active) 0xFFFFFFFF.toInt() else palette.onChrome),
                            ),
                        ) {
                            Text(filter.label, maxLines = 1, color = if (active) Color.White else Color(palette.onChrome))
                        }
                    }
                }
            }
        } else null,
        content = { modifier ->
            cumulo.ui.components.PageLoadFrame(ui, dest, modifier, onRetry = { state.launch { state.reload() } }) { pageModifier ->
            pageStateHolder.SaveableStateProvider(dest.name) {
            when (dest) {
                Destination.SCHEDULE -> SchedulePage(
                    state = state,
                    modifier = pageModifier,
                    calendarExpanded = calendarExpanded,
                    onCalendarExpandedChange = { calendarExpanded = it },
                    filter = scheduleFilter,
                    onFilterChange = { scheduleFilter = it },
                    onEdit = { row ->
                        // 时间线上的一行可能是**一次性任务**，也可能是**习惯的当天实例**
                        // （`occurrenceId` 非空）两者的编辑弹窗不同：
                        // 任务改标题/时刻，习惯改标题/重复规则/时刻
                        scope.launch {
                            val isHabit = row.item.taskSubtype == cumulo.core.model.TaskSubtype.HABIT ||
                                row.occurrenceId != null
                            if (isHabit) {
                                // 时刻从**排期**读（见 `PageState.scheduledTimeOf`）：
                                // 实例上的 minute 只代表这一次，排期上的才是这条习惯的时刻
                                val scheduled = state.scheduledTimeOf(row.item.id)
                                habitSeed = EditorSeed(
                                    editingId = row.item.id,
                                    minute = scheduled?.first,
                                    second = scheduled?.second,
                                    title = row.item.title,
                                    values = row.values,
                                    repeat = state.repeatOf(row.item.id),
                                )
                            } else {
                                bubbleSeed = EditorSeed(
                                    editingId = row.item.id,
                                    minute = row.item.dueMinute,
                                    second = row.item.dueSecond,
                                    title = row.item.title,
                                    values = row.values,
                                )
                            }
                        }
                    },
                    focus = focusRequest,
                    onFocusConsumed = onFocusConsumed,
                )
                Destination.HABIT -> HabitPage(
                    state = state,
                    modifier = pageModifier,
                    onEdit = { row ->
                        scope.launch {
                            val scheduled = state.scheduledTimeOf(row.item.id)
                            habitSeed = EditorSeed(
                                editingId = row.item.id,
                                minute = scheduled?.first,
                                second = scheduled?.second,
                                title = row.item.title,
                                values = row.values,
                                repeat = state.repeatOf(row.item.id),
                            )
                        }
                    },
                )
                Destination.PLAN -> PlanPage(state = state, modifier = pageModifier)
                Destination.SETTINGS -> SettingsPage(
                    state = state,
                    theme = theme,
                    fontScale = fontScale,
                    onFontScaleChange = onFontScaleChange,
                    notificationsEnabled = notificationsEnabled,
                    onNotificationsChanged = { enabled ->
                        notificationsEnabled = enabled
                        state.launch {
                            state.setNotificationsEnabled(enabled)
                            if (!enabled) cumulo.app.notify.ReminderAlarmService.stop(context)
                            // 关掉提醒要把已排的闹钟也对掉一遍，否则"关了还在响"
                            cumulo.app.boot.ReconcileScheduler.enqueue(context, cold = false)
                        }
                    },
                    muted = muted,
                    onMutedChanged = { value ->
                        muted = value
                        state.launch {
                            state.setMuted(value)
                            if (value) cumulo.app.notify.ReminderAlarmService.stop(context)
                            cumulo.app.notify.NotificationChannelRegistrar.applyMute(context, value)
                        }
                    },
                    section = settingsSection,
                    onOpenSection = { settingsSection = it },
                    modifier = pageModifier,
                    onClearAll = {
                        runDataOperation {
                            val outcome = withContext(Dispatchers.IO) {
                                runCatching {
                                    state.clearAll()
                                }
                            }
                            val result = outcome.getOrNull()
                            if (result?.ok == true) {
                                finishDataChange("已清空")
                            } else {
                                result?.reasons?.joinToString("；") ?: "清空未完成，请稍后重试"
                            }
                        }
                    },
                    onResetToDefaults = {
                        runDataOperation {
                            val failure = withContext(Dispatchers.IO) {
                                runCatching { state.resetToDefaults() }
                                    .fold(
                                        onSuccess = { success -> if (success) null else "重置未完成，已回滚本次更改" },
                                        onFailure = { "无法创建备份或完成重置，数据未改动" },
                                    )
                            }
                            failure ?: finishDataChange("已重置", resetTheme = true)
                        }
                    },
                    onExport = { showExportChoice = true },
                    onImport = ::chooseImport,
                )
            }
            }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    )

    // ── 导出格式选择与失败提示 ──────────────────────────────────────────
    if (showExportChoice) {
        AlertDialog(
            onDismissRequest = { showExportChoice = false },
            title = { Text("导出") },
            text = { Text("选择导出格式和保存位置") },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.M)) {
                    ExportFormat.entries.forEach { format ->
                        val label = if (format == ExportFormat.JSON) "JSON" else "Markdown"
                        OutlinedButton(
                            onClick = {
                                exportFormat = format
                                showExportChoice = false
                                exportLauncher.launch(exportFileName(format))
                            },
                            modifier = Modifier.weight(1f),
                            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(cumulo.ui.theme.Radius.BUTTON),
                        ) { Text(label, color = MaterialTheme.colorScheme.onSurface) }
                    }
                }
            },
        )
    }
    exportError?.let { message ->
        AlertDialog(
            onDismissRequest = { exportError = null },
            title = { Text("导出失败") },
            text = { Text(message) },
            confirmButton = {
                OutlinedButton(onClick = { exportError = null }, colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )) { Text("关闭") }
            },
        )
    }
    dataMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { dataMessage = null },
            title = { Text("操作结果") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(message, fontSize = TypeScale.CAPTION)
                }
            },
            confirmButton = {
                OutlinedButton(onClick = { dataMessage = null }, colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )) { Text("关闭") }
            },
        )
    }

    if (importPreparing) {
        AlertDialog(onDismissRequest = {}, title = { Text("正在读取文件…") }, confirmButton = {})
    }
    importError?.let { message ->
        AlertDialog(onDismissRequest = { importError = null }, title = { Text("无法导入") },
            text = { Text(message) }, confirmButton = {
                OutlinedButton(onClick = { importError = null }, colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )) { Text("关闭") }
            })
    }

    // ── 气泡编辑器（日程页底栏「＋」新建与长按「编辑」共用）──────────────
    var editorSaving by remember { mutableStateOf(false) }
    bubbleSeed?.let { seed ->
        BubbleEditorDialog(
            dimensions = state.dimensions,
            isEdit = seed.editingId != null,
            initialTitle = seed.title,
            initialMinute = seed.minute,
            initialSecond = seed.second,
            initialValues = seed.values,
            saving = editorSaving,
            onDismiss = { bubbleSeed = null },
            onConfirm = { title, minute, second, values ->
                if (!editorSaving) state.launch {
                    editorSaving = true
                    try {
                    val editingId = seed.editingId
                    if (editingId != null) {
                        state.updateBubble(editingId, title, minute, second, values)
                    } else {
                        state.createBubble(title, minute, values, second)
                    }
                    bubbleSeed = null
                    } finally { editorSaving = false }
                }
            },
        )
    }

    // ── 习惯编辑器（习惯页 / 时间线底栏「＋」与长按「编辑」共用）──────────
    habitSeed?.let { seed ->
        HabitEditorDialog(
            dimensions = state.dimensions,
            initialTitle = seed.title,
            initialRepeat = seed.repeat,
            initialMinute = seed.minute,
            initialSecond = seed.second,
            initialValues = seed.values,
            saving = editorSaving,
            onDismiss = { habitSeed = null },
            onConfirm = { title, repeat, minute, second, values ->
                if (!editorSaving) state.launch {
                    editorSaving = true
                    try {
                    val editingId = seed.editingId
                    if (editingId != null) {
                        state.updateHabit(editingId, title, repeat, minute, second, values)
                    } else {
                        state.createHabit(title, repeat, minute, values, second)
                    }
                    habitSeed = null
                    } finally { editorSaving = false }
                }
            },
        )
    }
}
