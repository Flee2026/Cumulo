package cumulo.core.model

import cumulo.core.scheduling.RepeatSpec

/**
 * 维度。**是配置，不是代码**——出厂定义来自 `assets/dimensions.md`，
 * 运行时的增删改在计划页完成，全程零改码。
 */
/**
 * 维度定义。
 *
 * ⚠ 月锚点 / 月预期等级 / 年锚点 / 年预期等级四列**已随 V3 删除**。
 * 需求原话：「那种年月等级预期的功能删掉吧，感觉有点多余」——
 * 它带来的成本是两个互相打架的百分比（按本月累计算一个、按本年累计算一个），
 * 而累计值只有一份，两个数字之间没有换算关系，于是两个都得解释一遍。
 * 现在进度只有一条：**本级内走了多少**（见 `DimensionValue.levelProgress`）。
 *
 * 维度**没有颜色**：界面不再按维度上色，颜色不是维度身份；
 * 旧库的 `color_hex` 由 V11 删除。
 */
data class Dimension(
    val key: String,
    val name: String,
    val sortOrder: Int = 0,
) {
    init {
        require(key.isNotBlank()) { "维度 key 不能为空" }
    }
}

/**
 * 条目种类。
 *
 * - [TASK]  会出现在日程/习惯里的气泡
 * - [PLAN]  计划任务表里的条目，只在计划页出现
 *
 * 原有的 `EVENT` 已删除：它是「日历事件」与「任务气泡」的二选一，
 * 而现在两者就是同一个东西。
 */
enum class ItemKind { TASK, PLAN }

/**
 * 任务子类型。
 *
 * - [HABIT] 按规则重复（每天/每周/每月）——习惯
 * - [TODO]   不重复——日程条目；没有时刻就是待办
 *
 * 原有的 `DAILY`（每天一次的日常）已合并进 [HABIT]：
 * 「每天一次」就是 `FREQ=DAILY`，两个概念对应同一条 RRULE，
 * 分开只会让"这条是日常还是习惯"变成一个没有答案的问题。
 */
enum class TaskSubtype { HABIT, TODO }

/**
 * 统一容器：一个气泡 = 一行 [Item]。
 *
 * ### 时间为什么放在这里而不是 `schedules`
 *
 * `schedules` + `occurrences` 只服务**会重复**的习惯。
 * 一次性任务的时刻直接记在条目上（`dueDate` + `dueMinute`）：
 * 给它造一条 `COUNT=1` 的 RRULE 再生成一条 occurrence，
 * 换不来任何能力，只会让"这条气泡为什么在两个地方各有一份时间"变成新的 bug 温床。
 */
data class Item(
    val id: String,
    val kind: ItemKind,
    val taskSubtype: TaskSubtype? = null,
    val title: String,
    val note: String? = null,
    val status: ItemStatus = ItemStatus.PENDING,
    /** 子任务指向父气泡。父行删除时子行级联删除（V2 建的自引用外键）。 */
    val parentId: String? = null,
    /** 气泡落在哪一天 `YYYY-MM-DD`；`null` = 不在时间线上（待办或习惯）。 */
    val dueDate: String? = null,
    /** 一天内的第几分钟 0..1439；`null` = 待办（没有时刻）。 */
    val dueMinute: Int? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int = 1,
    val ownerId: String = "local",
    /** 一天内的第几秒（相对于 dueMinute），旧条目升级后为 0。 */
    val dueSecond: Int? = dueMinute?.let { 0 },
    /** 进入回收站的时刻（UTC ms）。NULL = 未删除。 */
    val deletedAt: Long? = null,
    /** 待办手工顺序；越大越靠前。非待办恒为 0。 */
    val sortOrder: Int = 0,
) {
    init {
        require(kind != ItemKind.TASK || taskSubtype != null) { "kind=task 必须带 task_subtype" }
        require(taskSubtype == null || kind == ItemKind.TASK) { "只有 kind=task 才有 task_subtype" }
        require(dueMinute == null || dueMinute in 0..1439) { "dueMinute 越界: $dueMinute" }
        require(dueSecond == null || dueSecond in 0..59) { "dueSecond 越界: $dueSecond" }
        require((dueMinute == null) == (dueSecond == null)) {
            "dueMinute 与 dueSecond 必须同时为空或同时有值"
        }
    }
}

/**
 * 会重复的事（习惯）的发生规则。
 *
 * ### 时间为什么是两个字段
 *
 * [startLocal] 是**壁钟** `YYYY-MM-DDTHH:mm[:ss]`，[repeat] 只决定"哪些天"，
 * 两者相乘才是下一次发生的时刻。壁钟必须存字符串而不是 UTC 毫秒——
 * 时区改了之后"每天早上 7 点"仍然是早上 7 点，而存 UTC 就变成别的时刻了。
 *
 * ### 没有任何终态字段
 *
 * RRULE 的 `COUNT` / `UNTIL` 与之同批删除：重复规则只有三个非负整数，
 * 没有"做几次为止"。因此 [status] 也只剩两个值——
 * 一个可被写进去却永远写不到的 `finished` 就是一条死规则。
 */
data class Schedule(
    val id: String,
    val itemId: String,
    val startLocal: String,
    val anchorTz: String,
    /** 结构化重复规则。`RepeatSpec.NONE` = 不重复（此时这条排期不该存在）。 */
    val repeat: RepeatSpec,
    val reminderOffsetMin: Int = 0,
    val status: ScheduleStatus = ScheduleStatus.ACTIVE,
    val version: Int = 1,
    val ownerId: String = "local",
)

/**
 * 排期状态。**只有两个值**。
 *
 * `FINISHED` 随 `COUNT` / `UNTIL` 一起删除——它唯一能被置成的地方就是
 * "重复次数用尽 / 已过截止日"，而新模型里这两种结束条件都不存在。
 * 保留一个没有任何写入方的枚举值，等于宣告"这里还有个状态"，
 * 于是每个读它的人都要去查它到底什么时候会出现。
 */
enum class ScheduleStatus { ACTIVE, CANCELLED }

/**
 * 习惯在某一天的实例。日程页时间线上的一个气泡。
 *
 * `localDate` + `localMinute` 是 [dueAtUtc] 的本地投影，落库一份才能按索引筛；
 * 只存 UTC 毫秒的话，每次排序都得在 Kotlin 侧换算并处理时区。
 */
data class Occurrence(
    val id: String,
    val scheduleId: String,
    val ordinal: Int,
    val dueAtUtc: Long,
    val localDate: String,
    val localMinute: Int,
    val status: OccurrenceStatus,
    val snoozeUntilUtc: Long? = null,
    val lastActionAt: Long? = null,
    val notificationId: Int? = null,
    val ownerId: String = "local",
)

/**
 * 实例状态。
 *
 * `ARCHIVED` 已删除（归档功能取消）；`PENDING` 与 `TRIGGERED` 合并——
 * 二者的区别只是"闹钟响没响过"，而响没响过不该改变它在时间线上的样子。
 */
enum class OccurrenceStatus { PENDING, DONE, DISMISSED, MISSED }

// 冻结机制已整体移除：`Freeze` / `freeze_periods` 表 / `ApplyFreeze` 命令 / 14 天额度全部删除。
// 理由：冻结是 Habitica 式游戏化留存手段（用额度免于断签惩罚），与本产品"记录真实状态"的定位
// 冲突——它让"连续天数"不再等于"实际连续做到的天数"，而是"用户是否动用了免罚额度"。
