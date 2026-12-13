package cumulo.ui.pages

import android.content.ActivityNotFoundException
import android.content.Intent
import android.app.AlarmManager
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import app.cumulo.mobile.R
import cumulo.core.model.ItemKind
import cumulo.core.model.TaskSubtype
import cumulo.ui.bubble.EditorChoiceGrid
import cumulo.ui.components.DialogActions
import cumulo.ui.components.BoundedDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import cumulo.ui.components.SelectionAction
import cumulo.ui.components.SelectionActionBar
import cumulo.ui.components.SelectionSemanticTone
import cumulo.ui.components.invertedSelection
import cumulo.ui.components.retainedSelection
import cumulo.ui.theme.BorderWidth
import cumulo.ui.theme.LocalAppPalette
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Space
import cumulo.ui.theme.TypeScale
import cumulo.ui.theme.controlBorderOn
import cumulo.ui.theme.ensureContrast
import cumulo.ui.theme.taskRowHeight

@Composable
internal fun RemindSettings(
    notificationsEnabled: Boolean,
    onNotificationsChanged: (Boolean) -> Unit,
    muted: Boolean,
    onMutedChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val container = remember(context) { cumulo.app.AppGraph.container(context) }
    var repeatCount by remember { mutableStateOf(6) }
    var repeatMinutes by remember { mutableStateOf(3) }
    var editRepeat by rememberSaveable { mutableStateOf(false) }
    var countDraft by rememberSaveable { mutableStateOf("") }
    var minutesDraft by rememberSaveable { mutableStateOf("") }
    var savingRepeat by remember { mutableStateOf(false) }
    var deviceStatus by remember { mutableStateOf(ReminderDeviceStatus()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun refreshStatus() {
        val alarm = context.getSystemService(AlarmManager::class.java)
        deviceStatus = ReminderDeviceStatus(
            notifications = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled(),
            exactAlarm = alarm?.canScheduleExactAlarms() == true,
        )
    }
    LaunchedEffect(Unit) {
        refreshStatus()
        val values = withContext(Dispatchers.IO) {
            container.queries.settings.let { it.repeatCount() to it.repeatIntervalMinutes() }
        }
        repeatCount = values.first
        repeatMinutes = values.second
    }
    DisposableEffect(lifecycle, muted) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refreshStatus() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    SettingGroup("通知") {
        SwitchRow(
            title = "允许提醒",
            subtitle = "关闭后不发送任务与习惯通知",
            checked = notificationsEnabled,
            onChange = onNotificationsChanged,
        )
        SettingDivider()
        SwitchRow(
            title = "声音与振动",
            subtitle = "使用闹钟音量；关闭后仅显示通知",
            checked = !muted,
            onChange = { ringing -> onMutedChanged(!ringing) },
        )
        SettingDivider()
        ActionRow(
            title = "重复提醒",
            subtitle = "每个事项共 $repeatCount 次，间隔 $repeatMinutes 分钟",
            onClick = {
                countDraft = repeatCount.toString()
                minutesDraft = repeatMinutes.toString()
                editRepeat = true
            },
        )
        SettingDivider()
        ActionRow(
            title = "系统通知设置",
            subtitle = if (deviceStatus.notifications) "管理通知权限与提醒方式" else "未允许通知，点击开启",
            onClick = {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                try {
                    context.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    error = "系统未提供通知设置页面"
                } catch (e: SecurityException) {
                    error = "无法打开通知权限设置"
                }
            },
        )
        SettingDivider()
        ActionRow(
            title = "精确提醒权限",
            subtitle = if (deviceStatus.exactAlarm) "已允许" else "未允许，提醒可能延迟",
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = android.net.Uri.parse("package:${context.packageName}")
                    })
                } catch (e: ActivityNotFoundException) {
                    error = "系统未提供精确提醒设置页面"
                } catch (e: SecurityException) {
                    error = "无法打开精确提醒设置"
                }
            },
        )
    }
    if (editRepeat) {
        val count = countDraft.toIntOrNull()
        val minutes = minutesDraft.toIntOrNull()
        val valid = count != null && count in 1..99 && minutes != null && minutes in 1..1440
        BoundedDialog(onDismissRequest = { if (!savingRepeat) editRepeat = false }) {
            Surface(shape = RoundedCornerShape(Radius.MD), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.M)) {
                    Text("重复提醒", fontSize = TypeScale.TITLE)
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(Space.S)) {
                        OutlinedTextField(
                            value = countDraft,
                            onValueChange = { countDraft = it.filter(Char::isDigit).take(2) },
                            label = { Text("总次数（含首次）") },
                            supportingText = { Text("1–99 次") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            enabled = !savingRepeat,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = minutesDraft,
                            onValueChange = { minutesDraft = it.filter(Char::isDigit).take(4) },
                            label = { Text("间隔（分钟）") },
                            supportingText = { Text("1–1440 分钟") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            enabled = !savingRepeat,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("点击通知中的“确定”即停止重复；保存后用于新提醒。", fontSize = TypeScale.CAPTION)
                    }
                    DialogActions(
                        onDismiss = { editRepeat = false },
                        dismissEnabled = !savingRepeat,
                        confirmEnabled = valid && !savingRepeat,
                        onConfirm = {
                            if (valid) scope.launch {
                                savingRepeat = true
                                try {
                                    withContext(Dispatchers.IO) {
                                        container.db.beginTransaction()
                                        try {
                                            container.queries.settings.setRepeatCount(count!!)
                                            container.queries.settings.setRepeatIntervalMinutes(minutes!!)
                                            container.db.setTransactionSuccessful()
                                        } finally { container.db.endTransaction() }
                                    }
                                    repeatCount = count!!
                                    repeatMinutes = minutes!!
                                    editRepeat = false
                                } catch (_: Exception) {
                                    error = "重复提醒设置保存失败，请重试"
                                } finally { savingRepeat = false }
                            }
                        },
                    )
                }
            }
        }
    }
    ErrorDialog(error) { error = null }
}

private data class ReminderDeviceStatus(
    val notifications: Boolean = false,
    val exactAlarm: Boolean = false,
)

@Composable
internal fun DataSettings(
    onExport: (() -> Unit)?,
    onImport: (() -> Unit)?,
    onOpenTrash: () -> Unit,
    onClear: () -> Unit,
    onReset: () -> Unit,
) {
    SettingGroup("导入与导出") {
        if (onExport != null) {
            ActionRow(
                title = "导出",
                subtitle = "导出条目与维度，不含完整历史记录",
                onClick = onExport,
            )
            SettingDivider()
        }
        if (onImport != null) {
            ActionRow(
                title = "导入",
                subtitle = "导入 Markdown 或 JSON，确认前可预览更改",
                onClick = onImport,
            )
            SettingDivider()
        }
        ActionRow(
            title = "回收站",
            subtitle = "删除后 3 天内可恢复",
            onClick = onOpenTrash,
        )
    }
    SettingGroup("数据重置") {
        ActionRow(
            title = "清空全部数据",
            subtitle = "删除全部条目与记录，保留维度设置",
            danger = true,
            onClick = onClear,
        )
        SettingDivider()
        ActionRow(
            title = "重置应用",
            subtitle = "清空数据，恢复默认维度、节假日与主题",
            danger = true,
            onClick = onReset,
        )
    }
}

@Composable
internal fun GeneralSettings(
    context: android.content.Context,
    fontScale: Float,
    onFontScaleChange: (Float) -> Unit,
) {
    var error by remember { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var ignoresBatteryOptimization by remember { mutableStateOf(false) }
    fun refreshBatteryStatus() {
        ignoresBatteryOptimization = runCatching {
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
    }
    LaunchedEffect(Unit) { refreshBatteryStatus() }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshBatteryStatus()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    SettingGroup("通用") {
        ActionRow(
            title = "系统日期与时间",
            subtitle = "调整设备日期、时间与时区",
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
                } catch (e: ActivityNotFoundException) {
                    error = "系统未提供日期与时间设置"
                } catch (e: SecurityException) {
                    error = "无法打开日期与时间设置"
                }
            },
        )
        SettingDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.S)) {
            Text("字体大小", fontSize = TypeScale.BODY)
            Text(
                "按手机系统字体大小缩放",
                fontSize = TypeScale.CAPTION,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            EditorChoiceGrid(
                options = FONT_SCALE_OPTIONS,
                label = { "${(it * 100).toInt()}%" },
                selected = { it == fontScale },
                onSelect = onFontScaleChange,
                compact = false,
                fixedItemSpacing = Space.XS,
            )
        }
        SettingDivider()
        ActionRow(
            title = "后台运行与自启动",
            subtitle = if (ignoresBatteryOptimization) {
                "已忽略电池优化；可继续检查系统的自启动设置"
            } else {
                "系统可能限制后台提醒；点击查看电池与自启动设置"
            },
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = android.net.Uri.parse("package:${context.packageName}")
                    })
                } catch (e: ActivityNotFoundException) {
                    error = "系统未提供应用详情页面"
                } catch (e: SecurityException) {
                    error = "无法打开应用详情设置"
                }
            },
        )
    }
    ErrorDialog(error) { error = null }
}

private val FONT_SCALE_OPTIONS = listOf(.75f, .90f, 1f, 1.10f, 1.25f)

@Composable
internal fun AboutSettings(context: android.content.Context) {
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf("检查中") }
    var release by remember { mutableStateOf<PublicRelease?>(null) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun checkLatestRelease() {
        if (checking) return
        checking = true
        updateState = "正在检查"
        scope.launch {
            val result = withContext(Dispatchers.IO) { fetchLatestPublicRelease() }
            result.fold(
                onSuccess = { latest ->
                    release = latest
                    val current = appVersion(context)
                    updateState = if (latest == null) {
                        "未找到公开版本"
                    } else if (isReleaseNewer(current, latest.tag)) {
                        "发现新版本 ${latest.tag}"
                    } else {
                        "已是最新版本（$current）"
                    }
                },
                onFailure = {
                    updateState = "暂时无法检查，请稍后重试"
                },
            )
            checking = false
        }
    }
    LaunchedEffect(Unit) { checkLatestRelease() }

    SettingGroup("应用信息") {
        InfoRow("版本", appVersion(context))
        SettingDivider()
        ActionRow(
            title = "检查更新",
            subtitle = updateState,
            onClick = ::checkLatestRelease,
        )
        release?.let { latest ->
            SettingDivider()
            ActionRow(
                title = "打开 ${latest.name.ifBlank { latest.tag }}",
                subtitle = "前往 GitHub Release",
                onClick = { openWebPage(context, latest.url) { error = it } },
            )
        }
        SettingDivider()
        ActionRow(
            title = "Cumulo GitHub 仓库",
            subtitle = REPOSITORY_URL,
            onClick = { openWebPage(context, REPOSITORY_URL) { error = it } },
        )
    }
    ErrorDialog(error) { error = null }
}

private fun openWebPage(context: android.content.Context, url: String, onError: (String) -> Unit) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        onError("没有可用的浏览器")
    } catch (e: SecurityException) {
        onError("无法打开链接")
    }
}

@Composable
private fun ErrorDialog(message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("无法完成") },
        text = { Text(message) },
        confirmButton = { OutlinedButton(onClick = onDismiss,
            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )) { Text("关闭") } },
    )
}

@Composable
internal fun TrashSettings(
    state: PageState,
    onRestore: (List<String>) -> Unit,
    onDelete: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = state.observe()
    val palette = LocalAppPalette.current
    val backgroundSecondary = Color(ensureContrast(MaterialTheme.colorScheme.onSurfaceVariant.toArgb(), palette.surface))
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val present = remember(ui.trash) { ui.trash.map { it.item.id }.toSet() }
    LaunchedEffect(present) {
        selected = retainedSelection(present, selected)
        if (selected.isEmpty()) confirmDelete = false
    }
    val groups = remember(ui.trash) {
        listOf(
            "任务" to ui.trash.filter {
                it.item.kind == ItemKind.TASK && it.item.taskSubtype != TaskSubtype.HABIT
            },
            "习惯" to ui.trash.filter {
                it.item.kind == ItemKind.TASK && it.item.taskSubtype == TaskSubtype.HABIT
            },
            "计划表" to ui.trash.filter { it.item.kind == ItemKind.PLAN },
        )
    }
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "删除后保留 3 天，之后永久清理",
                fontSize = TypeScale.CAPTION,
                color = backgroundSecondary,
                modifier = Modifier.weight(1f),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = Space.M, end = Space.M, bottom = Space.S),
            verticalArrangement = Arrangement.spacedBy(Space.XS),
        ) {
            if (ui.trash.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = Space.XL),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Space.S),
                    ) {
                        Text("回收站为空", fontSize = TypeScale.BODY)
                        Text(
                            "最近删除的条目会显示在这里",
                            fontSize = TypeScale.CAPTION,
                            color = backgroundSecondary,
                        )
                    }
                }
            }
            for ((title, rows) in groups) {
                if (rows.isEmpty()) continue
                item(key = "group:$title", contentType = "group") {
                    Text(
                        "$title · ${rows.size}",
                        fontSize = TypeScale.BODY_SM,
                        color = backgroundSecondary,
                        modifier = Modifier.padding(top = Space.M, bottom = Space.XS),
                    )
                }
                items(rows, key = { "trash:${it.item.id}" }, contentType = { "entry" }) { row ->
                    TrashRow(
                        row = row,
                        checked = row.item.id in selected,
                        onCheckedChange = { checked ->
                            selected = if (checked) selected + row.item.id else selected - row.item.id
                        },
                    )
                }
            }
        }
        if (selected.isNotEmpty()) {
            SelectionActionBar(
                count = selected.size,
                onInvert = {
                    selected = invertedSelection(present, selected)
                    if (selected.isEmpty()) confirmDelete = false
                },
                actions = listOf(
                    SelectionAction(R.drawable.ic_close, "取消选择", {
                        selected = emptySet()
                        confirmDelete = false
                    }),
                    SelectionAction(R.drawable.ic_back, "恢复", { onRestore(selected.toList()) }),
                    SelectionAction(
                        R.drawable.ic_trash,
                        "永久删除",
                        { confirmDelete = true },
                        semanticTone = SelectionSemanticTone.DANGER,
                    ),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (confirmDelete && selected.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("永久删除") },
            text = { Text("永久删除选中的 ${selected.size} 项？此操作无法撤销。") },
            confirmButton = {
                DialogActions(
                    onDismiss = { confirmDelete = false },
                    onConfirm = {
                        confirmDelete = false
                        onDelete(selected.toList())
                    },
                    confirmLabel = "永久删除",
                    destructive = true,
                )
            },
        )
    }
}

@Composable
private fun TrashRow(
    row: ItemRow,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalAppPalette.current
    val background = palette.bubble
    val foreground = palette.on(background)
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = taskRowHeight()),
        shape = RoundedCornerShape(Radius.SM),
        color = Color(background),
        border = BorderStroke(
            BorderWidth.THIN,
            if (checked) Color(palette.controlBorderOn(background)) else Color(cumulo.ui.theme.blendColor(background, foreground, .14f)),
        ),
    ) {
        Row(
            modifier = Modifier
                .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
                .padding(horizontal = Space.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(row.item.title, fontSize = TypeScale.BODY, color = Color(foreground), maxLines = 1)
                Text(
                    "删除于 ${deletedLabel(row.item.deletedAt)}",
                    fontSize = TypeScale.CAPTION,
                    color = Color(ensureContrast(MaterialTheme.colorScheme.onSurfaceVariant.toArgb(), background)),
                )
            }
            Icon(
                painter = painterResource(
                    if (row.displayStatus == cumulo.core.model.ItemStatus.DONE) R.drawable.ic_status_done
                    else R.drawable.ic_status_pending,
                ),
                contentDescription = if (row.displayStatus == cumulo.core.model.ItemStatus.DONE) "已完成" else "未完成",
                tint = Color(ensureContrast(
                    if (row.displayStatus == cumulo.core.model.ItemStatus.DONE) palette.semantic.success
                    else palette.semantic.pending,
                    background,
                    3.0,
                )),
                modifier = Modifier.padding(horizontal = Space.S),
            )
            Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(Space.S))
        }
    }
}

private fun deletedLabel(at: Long?): String {
    if (at == null) return "未知"
    val zone = java.time.ZoneId.systemDefault()
    return java.time.Instant.ofEpochMilli(at).atZone(zone)
        .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}

@Composable
internal fun SettingGroup(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.L),
        shape = RoundedCornerShape(Radius.MD),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            Text(
                text = title,
                fontSize = TypeScale.BODY_SM,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    start = Space.L,
                    end = Space.L,
                    top = Space.M,
                    bottom = Space.XS,
                ),
            )
            SettingDivider()
            content()
        }
    }
}

@Composable
internal fun SettingDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = Space.L),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = Space.L, vertical = Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = TypeScale.BODY)
            Text(
                text = subtitle,
                fontSize = TypeScale.CAPTION,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ActionRow(
    title: String,
    subtitle: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Space.L, vertical = Space.S),
    ) {
        Text(
            text = title,
            fontSize = TypeScale.BODY,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            fontSize = TypeScale.CAPTION,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(modifier = Modifier.padding(horizontal = Space.L, vertical = Space.S)) {
        Text(text = label, fontSize = TypeScale.CAPTION, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, fontSize = TypeScale.BODY)
    }
}

/** 只显示安装包的用户可见版本名。 */
private fun appVersion(context: android.content.Context): String = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    info.versionName?.takeIf { it.isNotBlank() } ?: "未知"
}.getOrDefault("未知")
