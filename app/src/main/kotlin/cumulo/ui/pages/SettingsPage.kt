package cumulo.ui.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import app.cumulo.mobile.R
import cumulo.ui.components.DialogActions
import cumulo.ui.theme.Radius
import cumulo.ui.theme.Size
import cumulo.ui.theme.Space
import cumulo.ui.theme.ThemeCustomization
import cumulo.ui.theme.TypeScale

@Composable
fun SettingsPage(
    state: PageState,
    theme: ThemeCustomization,
    fontScale: Float,
    onFontScaleChange: (Float) -> Unit,
    notificationsEnabled: Boolean,
    onNotificationsChanged: (Boolean) -> Unit,
    muted: Boolean,
    onMutedChanged: (Boolean) -> Unit,
    section: SettingsSection?,
    onOpenSection: (SettingsSection?) -> Unit,
    modifier: Modifier = Modifier,
    onClearAll: () -> Unit,
    onResetToDefaults: () -> Unit,
    onExport: (() -> Unit)? = null,
    onImport: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sectionStateHolder = rememberSaveableStateHolder()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }

    sectionStateHolder.SaveableStateProvider(section?.name ?: "root") {
        if (section == null) {
            SettingsRoot(onOpenSection = onOpenSection, modifier = modifier)
        } else if (section == SettingsSection.TRASH) {
            TrashSettings(
                state = state,
                onRestore = { ids -> state.launch { state.restoreBatch(ids) } },
                onDelete = { ids -> state.launch { state.purgeTrashRoots(ids) } },
                modifier = modifier,
            )
        } else {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = Space.M),
                verticalArrangement = Arrangement.spacedBy(Space.M),
            ) {
                when (section) {
                    SettingsSection.REMIND -> RemindSettings(
                        notificationsEnabled = notificationsEnabled,
                        onNotificationsChanged = onNotificationsChanged,
                        muted = muted,
                        onMutedChanged = onMutedChanged,
                    )

                    SettingsSection.APPEARANCE -> AppearanceSettings(theme)

                    SettingsSection.DATA -> DataSettings(
                        onExport = onExport,
                        onImport = onImport,
                        onOpenTrash = { onOpenSection(SettingsSection.TRASH) },
                        onClear = { confirmClear = true },
                        onReset = { confirmReset = true },
                    )

                    SettingsSection.GENERAL -> GeneralSettings(context, fontScale, onFontScaleChange)

                    SettingsSection.ABOUT -> AboutSettings(context)

                    SettingsSection.TRASH -> Unit
                }
            }
        }
    }

    if (confirmClear) {
        TypedConfirmDialog(
            title = "清空全部数据",
            body = "任务、习惯、计划表与全部记录将被永久删除。\n\n" +
                "操作前会自动备份；备份失败则停止。删除后需通过备份恢复。",
            word = "清空",
            confirmLabel = "清空",
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                onClearAll()
            },
        )
    }
    if (confirmReset) {
        TypedConfirmDialog(
            title = "重置应用",
            body = "永久删除全部数据，并恢复默认维度、节假日与主题。\n\n" +
                "操作前会自动备份；备份失败则停止。",
            word = "重置",
            confirmLabel = "重置",
            onDismiss = { confirmReset = false },
            onConfirm = {
                confirmReset = false
                onResetToDefaults()
            },
        )
    }
}

/** 设置子页。标签与 `CumuloApp` 的顶栏标题同源。 */
enum class SettingsSection(
    val label: String,
    val subtitle: String,
    val icon: Int,
) {
    REMIND("通知", "提醒、声音与系统权限", R.drawable.ic_remind),
    APPEARANCE("外观", "主题预设与颜色", R.drawable.ic_appearance),
    DATA("数据", "导出、导入与回收站", R.drawable.ic_data),
    GENERAL("通用", "系统时间、字体与后台运行", R.drawable.ic_general),
    ABOUT("关于", "版本、更新与仓库", R.drawable.ic_info),
    TRASH("回收站", "3 天内删除的条目", R.drawable.ic_trash),
}

@Composable
private fun SettingsRoot(onOpenSection: (SettingsSection?) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.L, vertical = Space.S),
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        // 回收站不在根列表里：它是「数据」下面的第三层，从数据页进。
        for (section in SettingsSection.entries.filter { it != SettingsSection.TRASH }) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenSection(section) },
                shape = RoundedCornerShape(Radius.MD),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Space.L, vertical = Space.M),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(section.icon),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(Size.ICON_MD),
                    )
                    Box(Modifier.size(Space.M))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(section.label, fontSize = TypeScale.BODY)
                        Text(
                            section.subtitle,
                            fontSize = TypeScale.CAPTION,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(Size.ICON_MD),
                    )
                }
            }
        }
    }
}

/**
 * 需要**逐字输入**的确认对话框。
 *
 * 这两个操作不可逆（事件不可变，清空即物理删除）。普通确认框只要求"点一下"，
 * 而点错的位置就在"清空全部数据"这一行旁边——多输入两个字的代价是 2 秒，
 * 换来的是这个操作不可能被误触。
 */
@Composable
fun TypedConfirmDialog(
    title: String,
    body: String,
    word: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val armed = typed == word
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                Text(text = body, fontSize = TypeScale.BODY_SM)
                OutlinedTextField(
                    value = typed,
                    onValueChange = { if (it.length <= word.length) typed = it },
                    label = { Text("输入「$word」以确认") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            DialogActions(
                onDismiss = onDismiss,
                onConfirm = { if (armed) onConfirm() },
                confirmLabel = confirmLabel,
                confirmEnabled = armed,
                destructive = true,
            )
        },
    )
}
