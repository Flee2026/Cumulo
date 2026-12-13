package cumulo.core.transaction

import cumulo.core.command.ClearAll
import cumulo.core.command.AdjustDimension
import cumulo.core.command.Command
import cumulo.core.command.CompleteBubble
import cumulo.core.command.DeleteItem
import cumulo.core.command.DismissOccurrence
import cumulo.core.command.ImportMarkdown
import cumulo.core.command.PurgeTrash
import cumulo.core.command.ResetToDefaults
import cumulo.core.command.PurgeTrashRoots
import cumulo.core.command.RescheduleOccurrence
import cumulo.core.command.RestoreItem
import cumulo.core.command.SkipBubble
import cumulo.core.command.SetCompletionState
import cumulo.core.command.SnoozeOccurrence
import cumulo.core.command.UndoCompletion
import cumulo.core.command.UpsertItem

/**
 * 事务模板的**领域侧契约**。纯 JVM，不含 SQL、不含 Android。
 *
 * 它只回答三件事，执行细节全留给 `data` 层：
 *
 *  1. **锁按什么顺序拿** —— 顺序不一致就是死锁（U-6）
 *  2. **哪些步骤按什么顺序走** —— 顺序错了就是双重计入
 *
 * 为什么把这两件放在领域层而不是埋在 DAO 里：它们决定了正确性，
 * 而正确性必须能被单测覆盖。埋进 `data` 层就只能上真机验证——那是最贵的方式。
 *
 * ### 相比原来少了什么
 *
 * 六步缩成四步：原来有 `TAKE_SEQ / WRITE_EVENT / REFRESH_PROJECTION /
 * UPDATE_STREAK_SETTLEMENT / JUDGE_ACHIEVEMENT / RESCHEDULE`，
 * 其中 `UPDATE_STREAK_SETTLEMENT` 与 `JUDGE_ACHIEVEMENT` 随连续天数与成就删除，
 * `REFRESH_PROJECTION` 降级为"直接更新 `dimension_state` 这一行"。
 * 六步里有一半是给已删功能铺路的，留着它们只会让每笔写入多两次无意义的写。
 */

/**
 * U-6 锁序。**声明顺序即全局顺序**，改动等于改并发语义。
 * 分组遵循"元数据 → 事实表 → 派生值 → 调度租约"。
 */
enum class LockTarget {
    APP_META,
    BEHAVIOR_EVENTS,
    DIMENSION_STATE,

    ITEMS,
    ITEM_DIMENSIONS,

    SCHEDULES,
    OCCURRENCES,
    ANDROID_ALARMS,

    DIMENSIONS,
    HOLIDAYS,
}

object LockOrder {
    /** 全局唯一顺序，data 层执行前必须经 [sorted] 排序。 */
    val CANONICAL: List<LockTarget> = LockTarget.entries.toList()

    /** 任意输入集合 → 固定顺序、去重。不同命令经此函数后锁序必然一致。 */
    fun sorted(targets: Iterable<LockTarget>): List<LockTarget> {
        val wanted = targets.toSet()
        return CANONICAL.filter { it in wanted }
    }

    /** 自检：已排好的序列本身就是规范序。data 层可在断言里用。 */
    fun isCanonical(ordered: List<LockTarget>): Boolean = ordered == sorted(ordered)
}

/** 事务步骤（DBDD §5.2）。**声明顺序即执行顺序**。 */
enum class TxStep {
    /** 取写入序号 `seq`。严格递增、不可复用。 */
    TAKE_SEQ,

    /** 写不可变事件 `behavior_events`。 */
    WRITE_EVENT,

    /** 更新 `dimension_state` 累计值。派生值，不是独立事实。 */
    REFRESH_DIMENSION_TOTALS,

    /** 重排受影响的闹钟租约。 */
    RESCHEDULE,
}

object TxTemplate {
    val STEPS: List<TxStep> = TxStep.entries.toList()

    /**
     * 每个命令需要哪些锁。锁集合可以不同，**顺序必须相同**——这正是 U-6 的意义：
     * 死锁不是因为锁太多，而是因为两条路径拿锁的顺序不同。
     */
    fun locksFor(command: Command): List<LockTarget> = LockOrder.sorted(
        when (command) {
            is CompleteBubble -> setOf(
                LockTarget.APP_META, LockTarget.BEHAVIOR_EVENTS, LockTarget.DIMENSION_STATE,
                LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS,
                LockTarget.OCCURRENCES, LockTarget.ANDROID_ALARMS,
            )
            is UndoCompletion -> setOf(
                LockTarget.APP_META, LockTarget.BEHAVIOR_EVENTS, LockTarget.DIMENSION_STATE,
                LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS,
            )
            is AdjustDimension -> setOf(
                LockTarget.APP_META, LockTarget.BEHAVIOR_EVENTS, LockTarget.DIMENSION_STATE,
            )
            // 跳过与撤销都不写事件：跳过只是把实例标成"不做"，撤销虽然追加事件，
            // 但它必须同时改 items.status，否则界面上会留着"已完成"。
            is SkipBubble -> setOf(LockTarget.ITEMS, LockTarget.OCCURRENCES)
            is SetCompletionState -> if (command.occurrenceId == null) {
                setOf(LockTarget.ITEMS)
            } else {
                setOf(LockTarget.OCCURRENCES)
            }
            // 拖动改时间只改实例时刻 + 重排闹钟，不碰事件与数值。
            is RescheduleOccurrence -> setOf(
                LockTarget.OCCURRENCES, LockTarget.SCHEDULES, LockTarget.ANDROID_ALARMS,
            )
            is SnoozeOccurrence -> setOf(LockTarget.OCCURRENCES, LockTarget.ANDROID_ALARMS)
            // dismiss 只改实例终态，不动闹钟租约（该租约此刻已是 fired）。
            // 少锁 ANDROID_ALARMS 是**有意的**：它与 snooze 的锁集合不同不是笔误。
            is DismissOccurrence -> setOf(LockTarget.OCCURRENCES)
            // 与 PurgeTrash 同一套六表清理，只是选择条件不同。
            is PurgeTrashRoots -> setOf(
                LockTarget.BEHAVIOR_EVENTS, LockTarget.DIMENSION_STATE,
                LockTarget.ITEMS, LockTarget.SCHEDULES, LockTarget.OCCURRENCES,
                LockTarget.ANDROID_ALARMS,
            )
            // 建条目要写 items / item_dimensions；带排期还要写 schedules。
            // 数值不在这里动——填了数值不等于施加，施加只发生在完成时。
            // 删排期同样要锁 SCHEDULES（它要删 schedules 与 occurrences 两处），
            // 否则"改标题 + 顺手删排期"这一笔会与对账路径在排期表上交叉。
            is UpsertItem -> when {
                // 建/改排期**不写** occurrences（实例由对账物化，见 `SqlReconcileGateway`），
                // 所以只锁到 SCHEDULES。删排期要级联删实例，才需要 OCCURRENCES。
                command.deleteSchedule -> setOf(
                    LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS, LockTarget.SCHEDULES,
                    LockTarget.OCCURRENCES,
                )
                command.schedule != null -> setOf(
                    LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS, LockTarget.SCHEDULES,
                )
                else -> setOf(LockTarget.ITEMS, LockTarget.ITEM_DIMENSIONS)
            }
            // 删除现在只是软删除：标记子树 + 取消排期 + 删这些排期的闹钟。
            // 事件、实例与条目本身都留着——回收站要能恢复。
            is DeleteItem -> setOf(
                LockTarget.ANDROID_ALARMS, LockTarget.SCHEDULES,
                LockTarget.OCCURRENCES, LockTarget.ITEMS,
            )
            // 恢复只清删除标记、把排期改回 active；对账随后在事务外补实例。
            is RestoreItem -> setOf(LockTarget.ITEMS, LockTarget.SCHEDULES)
            // 清理是原来的硬删除：退数值、删事件、删闹钟/实例/排期/子树。
            is PurgeTrash -> setOf(
                LockTarget.BEHAVIOR_EVENTS, LockTarget.DIMENSION_STATE,
                LockTarget.ITEMS, LockTarget.SCHEDULES, LockTarget.OCCURRENCES,
                LockTarget.ANDROID_ALARMS,
            )
            // 导入与清空都是跨表批量写入，锁全集。
            // 这里不能"少锁几张表图省事"：两者都是一次跨表的批量写入，
            // 少锁的任何一张表都可能在事务外被别的路径同时改。
            is ImportMarkdown -> LockTarget.entries.toSet()
            is ClearAll -> LockTarget.entries.toSet()
            // 重置 = 清空 + 把维度恢复出厂，因此维度表也要锁。
            is ResetToDefaults -> LockTarget.entries.toSet()
        },
    )
}

/** 一次事务的计划。构造即校验——拿错顺序的计划根本造不出来。 */
data class TxPlan(
    val steps: List<TxStep> = TxTemplate.STEPS,
    val locks: List<LockTarget>,
) {
    init {
        // ① 锁序必须是 U-6 规范序。顺序不一致即死锁入口：
        // 两条路径拿同一批锁但顺序不同，必成环。
        require(locks.isNotEmpty()) { "事务必须锁定至少一张表" }
        require(LockOrder.isCanonical(locks)) {
            "锁序必须是 U-6 规范序：${LockOrder.sorted(locks)} ≠ $locks"
        }

        // ② 步骤必须**完整**按模板顺序执行。
        // 只要求"出现的步骤顺序正确"是不够的——那等于允许漏掉 RESCHEDULE，
        // 造成闹钟租约与事件流分闸。这里要求与模板**逐位相等**。
        require(steps.size == TxTemplate.STEPS.size) {
            "步骤必须完整执行，不得省略或追加：期望 ${TxTemplate.STEPS.size} 步，实际 ${steps.size} 步"
        }
        require(steps == TxTemplate.STEPS) {
            "步骤必须严格按模板顺序：${TxTemplate.STEPS}，实际 $steps"
        }
    }

    companion object {
        /**
         * 由命令推导事务计划。
         *
         * 撤销额外断言：必须持有 `BEHAVIOR_EVENTS` 锁，且目标事件 id、
         * 日期、幂等键均非空。撤销是追加补偿事件而非 UPDATE，
         * 缺锁或字段缺失都会让撤销与原始事件落在并发路径上，破坏幂等。
         */
        fun of(command: Command): TxPlan {
            when (command) {
                is UndoCompletion -> {
                    require(command.targetEventId.isNotBlank()) {
                        "撤销必须指定目标事件 id，否则无法追加补偿事件"
                    }
                    require(command.localDate.isNotBlank()) {
                        "撤销必须携带目标日期，否则无法定位待撤销事件"
                    }
                    require(command.clientOpId.isNotBlank()) {
                        "撤销必须携带幂等键，否则补偿事件可能重复计入"
                    }
                    require(LockTarget.BEHAVIOR_EVENTS in TxTemplate.locksFor(command)) {
                        "撤销事务必须锁定 BEHAVIOR_EVENTS，否则补偿事件与原始事件并发写入"
                    }
                }
                is CompleteBubble -> {
                    require(command.clientOpId.isNotBlank()) {
                        "完成必须携带客户端幂等 id，否则连点多次会重复施加数值"
                    }
                }
                is SetCompletionState -> {
                    require(command.itemId.isNotBlank()) { "完成状态必须指定条目" }
                    require(command.occurrenceId == null || command.occurrenceId.isNotBlank()) {
                        "实例 id 不能为空"
                    }
                    require(command.atUtcMs > 0) { "完成状态必须携带有效时间" }
                }
                is AdjustDimension -> {
                    require(command.dimensionKey.isNotBlank()) {
                        "调整维度必须指定维度 key"
                    }
                    require(command.clientOpId.isNotBlank()) {
                        "调整维度必须携带客户端幂等 id"
                    }
                    require(command.delta.isFinite() && command.delta != 0.0) {
                        "调整维度必须是有限且非零的差值"
                    }
                }
                else -> Unit
            }
            return TxPlan(locks = TxTemplate.locksFor(command))
        }
    }
}


