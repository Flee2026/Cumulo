package cumulo.core.command

import cumulo.core.model.Item
import cumulo.core.scheduling.RepeatSpec

/**
 * 领域写入命令，统一经事务模板执行。
 * 习惯实例和一次性任务共用 [CompleteBubble] 完成并施加维度数值。
 */
sealed interface Command

/**
 * 新建或更新一个气泡。
 *
 * 创建和更新必须经统一事务模板执行。
 *
 * @param dimensionValues 气泡上填的维度数值。空 map = 不涉及任何维度。
 * @param schedule 习惯的重复规则；`null` = 不重复（一次性气泡）。
 * @param deleteSchedule 显式删掉该条目的排期（含它的实例）。
 *
 * ### 为什么需要 `deleteSchedule` 而不是"schedule = null 就是删"
 *
 * `schedule = null` 的语义是"这次不动排期"——新建一次性气泡、改标题、
 * 改时刻都走它，若同时被理解为"删排期"，改个标题就会把习惯的重复规则删掉。
 * 而"把习惯改成不重复"确实要删掉排期，那是**另一个意图**，因此是另一个字段。
 *
 * 它必须也在事务模板里：删排期要写 `schedules` 与 `occurrences`，
 * 绕过 `UpsertItem` 直接 `DELETE` 就绕过了锁序（见 `TxTemplate.locksFor`）。
 */
data class UpsertItem(
    val item: Item,
    val dimensionValues: Map<String, Double> = emptyMap(),
    val schedule: UpsertSchedule? = null,
    val deleteSchedule: Boolean = false,
) : Command

/**
 * 随习惯一起创建的排期。
 *
 * [repeat] 取代原来的 RRULE 字符串：`RepeatSpec.NONE` = 不重复。
 * 界面上它是三个滚轮（年 / 月 / 天），默认全 0。
 */
data class UpsertSchedule(
    val id: String,
    val repeat: RepeatSpec,
    val startLocal: String,
    val anchorTz: String,
    val reminderOffsetMin: Int = 0,
)

/**
 * 完成一个气泡。
 *
 * 这是**唯一**施加维度数值的入口：不论是习惯的当天实例还是一次性气泡，
 * 完成都调用它，也都按 [dimensionValues] 施加。
 *
 * ### 为什么完成才施加，而不是"填了就立刻施加"
 *
 * 填数值和做成一件事在现实里是两回事。先把「体质 +30」记下来、月底发现
 * 一次都没真做，那条记录就成了一句空话。数值随完成一起落库，
 * 意味着**每个累计值背后都有一个真实完成过的气泡**。
 */
data class CompleteBubble(
    val itemId: String,
    /** 习惯实例：带 occurrenceId；一次性气泡：`null`。 */
    val occurrenceId: String? = null,
    val dimensionValues: Map<String, Double> = emptyMap(),
    val occurredAtUtc: Long,
    val tzName: String,
    val clientOpId: String,
    /** 审计来源：界面完成 = USER，通知动作 = NOTIFICATION。 */
    val source: cumulo.core.model.EventSource = cumulo.core.model.EventSource.USER,
) : Command

/**
 * 手动调整维度总值。
 *
 * 不直接 UPDATE `dimension_state`：总值必须是可重建的事实，调整也要留下
 * 一条事件；否则一次手改之后，事件回放得到的总值与界面显示分岔。
 * `delta` 是相对当前总值的差值，`subjectId = dimension:<key>`。
 */
data class AdjustDimension(
    val dimensionKey: String,
    val delta: Double,
    val occurredAtUtc: Long,
    val tzName: String,
    val clientOpId: String,
) : Command

/** 跳过：不做。**不施加任何维度数值**，也不会在第二天变成"错过"。 */
data class SkipBubble(
    val itemId: String,
    val occurrenceId: String? = null,
) : Command

data class SetCompletionState(
    val itemId: String,
    val occurrenceId: String? = null,
    val complete: Boolean,
    val atUtcMs: Long,
) : Command

/**
 * 撤销一次完成：把数值减回去。
 *
 * 追加一条反向事件（`deltas` 取负），**不 UPDATE、不删除**——
 * 事件不可变是全系统唯一地基，改它就要重写整个状态推导。
 */
data class UndoCompletion(
    val itemId: String,
    val localDate: String,
    val targetEventId: String,
    val clientOpId: String,
    /** 习惯实例：撤销只复位这一次；一次性气泡为 `null`。 */
    val occurrenceId: String? = null,
) : Command

/**
 * 拖动气泡改时间。
 *
 * 只改这一次，不改重复规则：习惯的规则仍按 [RepeatSpec] 走，
 * 用户改的是"今天这一次挪到几点"。跨天请走 [UpsertItem] 改 dueDate。
 */
data class RescheduleOccurrence(
    val occurrenceId: String,
    val newLocalMinute: Int,
) : Command

/**
 * 永久删除回收站里的**指定根**。与 [PurgeTrash] 共用同一套六表清理，
 * 只是选择条件从“早于保留期”改成“用户选中的 id”。
 *
 * 删除不可恢复，调用方必须先确认。
 */
data class PurgeTrashRoots(val itemIds: List<String>) : Command

/** Snooze 不新建 Occurrence，只更新时间。 */
data class SnoozeOccurrence(
    val occurrenceId: String,
    val snoozeUntilUtc: Long,
) : Command

/**
 * 忽略（跳过）一个习惯实例：`occurrences.status = 'dismissed'`。
 *
 * ### 与 Snooze 是两件事
 *
 * `SnoozeOccurrence` 只是把提醒往后挪，实例**仍是待办**；
 * dismiss 是"这件我今天不做"。二者若合并成"关掉通知"，
 * 用户明确跳过的事会在第二天变成一条凭空出现的"错过"。
 */
data class DismissOccurrence(val occurrenceId: String) : Command

/**
 * 删除条目（含其子任务）——**进回收站，不是物理删除**。
 *
 * 排期置 `cancelled`（对账跳过它，不再生成本地实例），这些排期名下的闹钟租约
 * 当场删掉（`android_alarms` 是文本关联，不在外键链上，不删就会"删了还在响"）。
 *
 * ### 为什么不在这里删事件与实例
 *
 * 回收站要能**恢复**。删掉事件就再也退不回数值，删掉实例就无法知道
 * 那些天发生过什么；而恢复之后用户期望看到的是原样的历史。
 * 真正的物理删除在 [PurgeTrash]（3 天后自动清理或用户手动清空）。
 *
 * @param itemId 子树根。子任务随父一起进回收站。
 */
data class DeleteItem(val itemId: String) : Command

/**
 * 从回收站恢复一棵子树。
 *
 * 清掉 `deleted_at`，并把这些条目的排期从 `cancelled` 改回 `active`。
 * 调用方随后必须跑一次对账：恢复期间没有生成的实例要补回来。
 */
data class RestoreItem(val itemId: String) : Command

/**
 * 清理回收站：把早于 3 天的删除根**物理**删掉。
 *
 * ### 这才是原来 [DeleteItem] 的语义
 *
 * 退数值（`retractItemValues`）+ 删事件 + 删闹钟 / 实例 / 排期 / 子树。
 * 保留为一个独立命令而不是仓储方法：它跨六张表，必须走统一事务模板的锁序。
 *
 * @param nowUtcMs 调用时刻。保留期由领域常量决定，不从库里读——
 *   那时钟回拨会让清理提前或永不发生。
 */
data class PurgeTrash(val nowUtcMs: Long) : Command

/**
 * 从 Markdown 文件夹导入。
 *
 * 必须走同一个事务模板：它写的是一整批，中途失败会留下"一半的事实"，
 * 而事件不可变，写进去就只能靠追加反向事件更正，届时无法区分哪些是导入的。
 *
 * ⚠ 与原 `ImportArchive` 的关键差别：**先全量解析成功才开事务**。
 * 解析失败时一行都不该写——否则用户改坏了一个 md 表格，
 * 半个库已经被覆盖，且哪些行进来了无从追溯。
 */
data class ImportMarkdown(
    val fileCount: Int,
    val itemCount: Int,
    val eventCount: Int,
    val dimensionCount: Int,
) : Command

/**
 * 清空全部业务数据。
 *
 * 与 [ImportMarkdown] 同理：它是一次跨表批量删除，必须走同一个事务，
 * 否则中途失败会留下半清状态——子表清了、父表没清，且**不会报错**
 * （FK 只在写入时校验）。
 */
data object ClearAll : Command

/**
 * 重置软件数据：清空业务数据**并**把维度恢复成出厂默认。
 *
 * 与 [ClearAll] 的区别只有一处，但那一处正是它存在的理由：
 * 用户删掉了一个维度之后，「恢复默认维度」没有别的入口——
 * 维度管理页已删除，md 导入需要他自己准备文件。
 */
data object ResetToDefaults : Command

/** 领域模型到命令的桥：新建气泡时常用到的形状。 */
fun newItem(
    id: String,
    title: String,
    kind: cumulo.core.model.ItemKind,
    subtype: cumulo.core.model.TaskSubtype?,
    nowUtcMs: Long,
    dueDate: String? = null,
    dueMinute: Int? = null,
    parentId: String? = null,
    dueSecond: Int? = dueMinute?.let { 0 },
): Item = Item(
    id = id,
    kind = kind,
    taskSubtype = subtype,
    title = title,
    status = cumulo.core.model.ItemStatus.PENDING,
    parentId = parentId,
    dueDate = dueDate,
    dueMinute = dueMinute,
    dueSecond = dueSecond,
    createdAt = nowUtcMs,
    updatedAt = nowUtcMs,
)

