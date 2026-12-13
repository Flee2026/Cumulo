package cumulo.core.md

import cumulo.core.model.Dimension
import cumulo.core.model.Item
import cumulo.core.model.ItemStatus
import cumulo.core.rules.Constants
import cumulo.core.scheduling.RepeatSpec

/**
 * Markdown 交换格式：**全项目唯一可手编的格式**。
 *
 * ### 为什么是 Markdown
 *
 * 用户的要求是「所有数据实际统一一种格式，只是导入导出可以有个中转」，
 * 且必须是「方便编辑」的。候选里：
 *
 * | 格式 | 可手编 | 能表达子任务/维度数值/月年预期 |
 * |---|---|---|
 * | JSON | ✗ 改一个逗号就废了 | ✓ |
 * | CSV | ✓ | ✗ 拍平成一行一列，子任务与嵌套维度圆不回来 |
 * | ZIP | ✗ 二进制 | ✓ 但要解压才能看 |
 * | **Markdown** | **✓** | **✓** |
 *
 * 所以 CSV 与 ZIP 一起退役，`manifest.json` + SHA-256 那套完整性校验也随之删除——
 * 换成"全部解析成功才开事务 + 干跑报告"。对一份要手改的文件来说，
 * "改坏了会明确报错并列出第几行第几列"比"sha256 对不上"有用得多。
 *
 * ### 格式约定（v3）
 *
 * **一份文档、一个 front-matter、一个时间戳**，下面按中文标题分节。
 * 表格而不是列表，因为列天然对齐、可 diff、且用任何编辑器都能改。
 *
 * ```
 * ---
 * version: 3
 * exported: 2026-10-04T21:30:00+08:00
 * ---
 * ## 待办
 * | 标题 | 日期 | 时间 | 状态 | 维度数值 | 父标题 | 顺序 |
 * |---|---|---|---|---|---|---|
 * ```
 *
 * **空列就是"没有"**：没填时刻 = 待办；没填父标题 = 顶层气泡。
 * 导出与导入共用同一套解析（[MdTable]），往返必须逐字节相同。
 *
 * v2 的 `## dimensions.md` 分节与各节自己的 front-matter 仍可导入：
 * 导入按标题名或旧文件名找节，缺列/多出的颜色列都宽容处理。
 */
object Md {

    /** 格式版本。v3 = 单 front-matter + 中文分节 + 任务顺序；导入兼容 v2。 */
    const val VERSION = 3

    /** 导出目录名。 */
    const val EXPORT_DIR_PREFIX = "cumulo-export-"

    /** 五个文件名。**刻意不用中文**：跨平台文件系统与 git 都更省事。 */
    object FileName {
        const val DIMENSIONS = "dimensions.md"
        const val HABITS = "habits.md"
        const val TASKS = "tasks.md"
        const val PLANS = "plans.md"
        const val SETTINGS = "settings.md"

        val ALL: List<String> = listOf(DIMENSIONS, HABITS, TASKS, PLANS, SETTINGS)
    }

    /**
     * 文档分节。标题给人看，fileName 只用于内部映射与旧格式。
     *
     * 导出时不再写 `## dimensions.md` 这种文件名标题——导出的是数据，
     * 不是五个虚拟文件。
     */
    enum class Section(val title: String, val fileName: String) {
        DIMENSIONS("维度", FileName.DIMENSIONS),
        HABITS("习惯", FileName.HABITS),
        TASKS("待办", FileName.TASKS),
        PLANS("计划", FileName.PLANS),
        SETTINGS("设置", FileName.SETTINGS),
        ;

        companion object {
            fun ofHeading(raw: String): Section? {
                val h = raw.trim()
                return entries.firstOrNull { it.title == h || it.fileName == h }
            }
        }
    }

    /**
     * `kind=habits` 的列。
     *
     * 习惯与任务分两个文件而不是同一张表加一列：因为两者的**必填项不同**
     * （习惯必有重复规则，任务必无），混在一张表里就会出现一整列
     * 对其中一种永远是空值——空列不区分"不适用"和"忘了填"。
     *
     * ### 重复规则拆成数值与选择器列，不是一列短语
     *
     * 需求原文：「重复规则里应该有自定义重复时间，默认 0 年 0 月 0 天（就是不重复），
     * 三个数字都可以调」。前一版是单列短语「每天 / 每周 / 每月」，有两个问题：
     *
     * 1. **表达不了并集**。「每周一三五 **且** 每月 1/2/7 号」不是三种之一，
     *    而它在 RRULE 里也没有语法（`FREQ` 只能有一个）——所以它必须是多列。
     * 2. **要维护一张双向中文映射表**，而映射表会出方向性错误：
     *    导出得到「每周MO」而导入认不出，于是**导出成功、导回失败**，
     *    数据看着完全正常。这正是 `MdRoundTripTest` 要拦的那一类。
     *
     * 拆成独立列后没有映射表了：写进去的是 `MO,WE,FR`、`1,15`、`1,12` 等值，
     * 读出来的是同一串文本，规则选择因此可以完整往返。
     *
     * 前三列与界面上的三个滚轮一一对应；后两列当前界面不暴露，
     * 留给手改 md 的场景（模型与存储都留着，空集合的成本是零）。
     */
    object HabitColumns {
        const val TITLE = "标题"
        const val REPEAT_YEARS = "重复年"
        const val REPEAT_MONTHS = "重复月"
        const val REPEAT_DAYS = "重复天"
        const val REPEAT_WEEKDAYS = "重复星期"
        const val REPEAT_MONTHDAYS = "重复几号"
        const val REPEAT_YEARMONTHS = "重复月份"
        const val TIME = "时间"
        const val STATUS = "状态"
        const val VALUES = "维度数值"
        val HEADER = listOf(
            TITLE, REPEAT_YEARS, REPEAT_MONTHS, REPEAT_DAYS, REPEAT_WEEKDAYS,
            REPEAT_MONTHDAYS, REPEAT_YEARMONTHS, TIME, STATUS, VALUES,
        ).joinToString(" | ", prefix = "| ", postfix = " |")
    }

    object TaskColumns {
        const val TITLE = "标题"
        const val DATE = "日期"
        const val TIME = "时间"
        const val STATUS = "状态"
        const val VALUES = "维度数值"
        const val PARENT = "父标题"
        const val ORDER = "顺序"
        val HEADER = listOf(TITLE, DATE, TIME, STATUS, VALUES, PARENT, ORDER)
            .joinToString(" | ", prefix = "| ", postfix = " |")
    }

    /**
     * `kind=plans` 的列。
     *
     * 「表格」承载计划条目的表格编码（见 `PlanTable.encode`）。它是**第 4 列**，
     * 并可缺省：上一版导出的文件只有三列，导入时按"没有表格"处理（都是空表）。
     * 版本号因此仍是 2——加一列而下游宽容，比抬版本号逼所有人重导一遍便宜。
     */
    object PlanColumns {
        const val TITLE = "标题"
        const val STATUS = "状态"
        const val VALUES = "维度数值"
        const val TABLE = "表格"
        val HEADER: String = listOf(TITLE, STATUS, VALUES, TABLE)
            .joinToString(" | ", prefix = "| ", postfix = " |")
    }

    object DimensionColumns {
        const val KEY = "key"
        const val NAME = "名称"
        const val ORDER = "顺序"
        val HEADER = listOf(KEY, NAME, ORDER).joinToString(" | ", prefix = "| ", postfix = " |")

        /** 旧 v2 的四列表头；颜色列读入后忽略。 */
        const val LEGACY_COLOR = "颜色"
    }

    /**
     * `维度数值` 单元格的编码：`体质=3;认知=1`。
     *
     * 用 `=` 与 `;` 而不是 JSON：这一格要被人在记事本里改，
     * `{"body":3}` 里的引号和逗号在中文输入法下很容易打错，
     * 而 `=` 和 `;` 打错的概率低得多，且打错后解析器会明确报出是哪个维度。
     * 空 = 该维度不参与本条（记 0）。
     */
    fun encodeValues(values: Map<String, Double>): String =
        values.entries
            .filter { it.value != 0.0 }
            .joinToString(";") { "${it.key}=${Constants.fmt6(it.value)}" }

    /** 解析 `维度数值` 单元格。空串 → 空 map。`key` 与 `=` 缺失即报错，不静默跳过。 */
    fun decodeValues(cell: String, where: String): Map<String, Double> {
        val text = cell.trim()
        if (text.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Double>()
        for (part in text.split(';')) {
            val token = part.trim()
            if (token.isEmpty()) continue
            val eq = token.indexOf('=')
            if (eq <= 0) {
                throw MdFormatException("$where：维度数值格式应为 维度=数值，收到 '$token'")
            }
            val key = token.substring(0, eq).trim()
            val raw = token.substring(eq + 1).trim()
            val value = raw.toDoubleOrNull()
                ?: throw MdFormatException("$where：维度 '$key' 的数值 '$raw' 不是数字")
            out[key] = value
        }
        return out
    }

    /** 状态字面量 → 枚举。中文状态与英文枚举双向对应，导出给人看，导入回到枚举。 */
    fun encodeStatus(status: ItemStatus): String = when (status) {
        ItemStatus.PENDING -> "未完成"
        ItemStatus.DONE -> "已完成"
        ItemStatus.SKIPPED -> "已跳过"
    }

    fun decodeStatus(cell: String, where: String): ItemStatus = when (cell.trim()) {
        "", "未完成" -> ItemStatus.PENDING
        "已完成" -> ItemStatus.DONE
        "已跳过" -> ItemStatus.SKIPPED
        else -> throw MdFormatException("$where：状态 '$cell' 不认识（可用：未完成 / 已完成 / 已跳过）")
    }

    /**
     * 习惯重复规则的**三列读入**。
     *
     * 需求原文：「重复规则里应该有自定义重复时间，默认 0 年 0 月 0 天（就是不重复），
     * 三个数字都可以调」。所以 md 里是三个独立列，而不是一列中文短语。
     *
     * 为什么拆列而不是写「每天 / 每周」一列：
     * - 「每周一三五 且 每月 1/2/7 号」是**并集**，一列短语装不下（见 [RepeatSpec]）；
     * - 三列数字与界面上的三个滚轮一一对应，用户手改文件时改的就是他看到的那三个数；
     * - 顺带消灭了"导出得到「每周MO」而导入认不出"这类方向性错误——
     *   没有中文映射表就没有查错方向的可能。
     *
     * 星期、几号与每年月份选择器各自独立存储，避免界面选择只能显示却无法生效。
     *
     * @throws MdFormatException 三列里出现非整数或负数。
     */
    fun decodeRepeat(
        years: String,
        months: String,
        days: String,
        weekdays: String,
        monthDays: String,
        where: String,
        yearMonths: String = "",
    ): RepeatSpec {
        fun num(cell: String, label: String): Int {
            val t = cell.trim()
            if (t.isEmpty()) return 0
            val v = t.toIntOrNull()
                ?: throw MdFormatException("$where：$label '$t' 不是整数")
            if (v < 0) throw MdFormatException("$where：$label 不能为负（收到 $v）")
            return v
        }
        val monthDaySet = runCatching { RepeatSpec.parseMonthDays(monthDays.replace('、', ',')) }
            .getOrElse { throw MdFormatException("$where：重复几号 '$monthDays' ${it.message}") }
        val weekdaySet = runCatching { RepeatSpec.parseWeekdays(weekdays) }
            .getOrElse { throw MdFormatException("$where：重复星期 '$weekdays' ${it.message}") }
        val yearMonthSet = runCatching { RepeatSpec.parseYearMonths(yearMonths.replace('、', ',')) }
            .getOrElse { throw MdFormatException("$where：重复月份 '$yearMonths' ${it.message}") }
        return RepeatSpec(
            years = num(years, "重复年"),
            months = num(months, "重复月"),
            days = num(days, "重复天"),
            weekdays = weekdaySet,
            monthDays = monthDaySet,
            yearMonths = yearMonthSet,
        )
    }

    /** 单文档 front-matter：只有一个 `exported` 时间戳。 */
    fun frontMatter(exportedLocal: String): String = buildString {
        appendLine("---")
        appendLine("version: $VERSION")
        appendLine("exported: $exportedLocal")
        appendLine("---")
        appendLine()
    }

}

/** 格式错误。**带位置信息**，因为用户是在改文件，ta 需要知道错在哪一行哪一列。 */
class MdFormatException(message: String) : Exception(message)

/** 导出所需的数据快照。core 层不含 IO，所以"读库"由 data 层做，"写成 md"由这里做。 */
data class MdSnapshot(
    val dimensions: List<Dimension>,
    val habits: List<Item>,
    val tasks: List<Item>,
    val plans: List<Item>,
    val dimensionValues: Map<String, Map<String, Double>>,
    /** item id → 结构化重复规则。**无排期的条目不出现在这个 map 里**（不是值为 null）。 */
    val schedules: Map<String, RepeatSpec>,
    val settings: Map<String, String>,
)
