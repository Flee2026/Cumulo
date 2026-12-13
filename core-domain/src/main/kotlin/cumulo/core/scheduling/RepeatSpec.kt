package cumulo.core.scheduling

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 重复规则（`RepeatSpec`）与它的展开。**取代 RFC 5545 RRULE。**
 *
 * ### 界面上只有三个数字
 *
 * 需求原文：「新建的任务重复规则里应该有自定义重复时间，默认 0 年 0 月 0 天
 * （就是不重复），三个数字都可以调（滚轮），这样就没必要有那个重复规则里
 * 选每天每周还是每月」。
 *
 * 三个数字就是 [years] / [months] / [days]：
 *
 * ```
 * 不重复 = 0 年 0 月 0 天   每天 = 0/0/1   每周 = 0/0/7
 * 每月     = 0/1/0          每年 = 1/0/0   每两周 = 0/0/14
 * ```
 *
 * ### 为什么 RRULE 表达不了这个
 *
 * 不只是"界面更友好"。RRULE 的 `FREQ` **只能有一个**，
 * 所以「每周一三五 **且** 每月 1/2/7 号」这种并集无法用单条 RRULE 描述——
 * 写成两条就得到两个独立的规则，而两个规则的并集在 RRULE 里没有语法。
 *
 * [RepeatSpec] 没有 FREQ 这个字段：它是三段间隔加两个选择器，
 * 命中**任意一条**即成立，于是并集是自然结果而不是特例。
 * [weekdays] 与 [monthDays] 目前界面不暴露，但保留在模型与存储里——
 * 删掉它们再想加回来就是一次迁移，而它们没有成本（两个空集合）。
 *
 * ### 最小粒度是「天」
 *
 * 没有 MINUTELY / HOURLY。需求的三个滚轮里最细的也是「天」，
 * 而一天之内的时刻属于 [cumulo.core.model.Schedule.startLocal]。
 * 于是「分钟/小时级重复要走窗口降级闹钟」那一整套判定也就没有了：
 * [SchedulePlanner.kindOf] 恒为精确，不再需要看频率。
 */
data class RepeatSpec(
    /** 每 N 年。同月的同一天。`0` = 不按年。 */
    val years: Int = 0,
    /** 每 N 月。同一天（短月没有该日就跳过，不回退到月末）。`0` = 不按月。 */
    val months: Int = 0,
    /** 每 N 天。`0` = 不按天。 */
    val days: Int = 0,
    /** 命中即成立：这几天的星期几。空 = 不用。 */
    val weekdays: Set<DayOfWeek> = emptySet(),
    /** 命中即成立：每月或所选年度月份的这几号（1..31）。短月没有该日就跳过。 */
    val monthDays: Set<Int> = emptySet(),
    /** 与 [monthDays] 组合成按年重复的月份选择器。空 = 按锚点月份重复。 */
    val yearMonths: Set<Int> = emptySet(),
) : java.io.Serializable {
    init {
        require(years >= 0) { "间隔年数不能为负: $years" }
        require(months >= 0) { "间隔月数不能为负: $months" }
        require(days >= 0) { "间隔天数不能为负: $days" }
        require(monthDays.all { it in 1..31 }) { "每月几号必须在 1..31，收到 $monthDays" }
        require(yearMonths.all { it in 1..12 }) { "每年月份必须在 1..12，收到 $yearMonths" }
    }

    /** 三个数字与两个选择器全空 = **不重复**。 */
    val isNone: Boolean
        get() = years == 0 && months == 0 && days == 0 &&
            weekdays.isEmpty() && monthDays.isEmpty() && yearMonths.isEmpty()

    /** 界面上给用户看的中文描述（导出与设置页共用一个出口）。 */
    fun describe(): String = buildString {
        append("每 ").append(years).append(" 年 ")
        append(months).append(" 月 ")
        append(days).append(" 天")
        if (weekdays.isNotEmpty()) {
            append(" · 每周")
            append(weekdays.sortedBy { it.value }.joinToString("、") { WEEKDAY_CN[it] ?: it.name })
        }
        if (monthDays.isNotEmpty()) {
            append(if (yearMonths.isEmpty()) " · 每月" else " · 日期")
            append(monthDays.sorted().joinToString("、") { "$it 号" })
        }
        if (yearMonths.isNotEmpty()) {
            append(" · 每年")
            append(yearMonths.sorted().joinToString("、") { "$it 月" })
        }
    }.replace("每 0 年 0 月 0 天", "不重复")

    companion object {
        val NONE = RepeatSpec()

        private val WEEKDAY_CN = mapOf(
            DayOfWeek.MONDAY to "周一", DayOfWeek.TUESDAY to "周二",
            DayOfWeek.WEDNESDAY to "周三", DayOfWeek.THURSDAY to "周四",
            DayOfWeek.FRIDAY to "周五", DayOfWeek.SATURDAY to "周六",
            DayOfWeek.SUNDAY to "周日",
        )

        /** 每天。 */
        fun daily() = RepeatSpec(days = 1)

        /**
         * 从库里的五列还原。**空串 = 不启用该选择器**，不是"匹配空集"。
         *
         * 单个选择器解析失败（值不在 1..31 之类）→ **该选择器被丢弃**，
         * 不抛异常：这些值是**上一版写进去的**，其中可能有手写 md 导入的怪东西，
         * 而丢一个选择器只会让这条排期少一种命中方式；
         * 抛异常则可能让整库打不开（V2 已经在这上面崩过一次）。
         * 三段间隔同理：负数夹到 0，而不是拒绝这一行。
         *
         * 但**用户手写的 md** 走的是 [cumulo.core.md.Md.decodeRepeat]，那条路径
         * 会明确报错并说清是哪一列——「读旧数据要宽容」与「读用户输入要严格」
         * 是两件不同的事，混在一处就会出现「我明明写错了却没报错」。
         */
        fun of(
            years: Int?,
            months: Int?,
            days: Int?,
            weekdaysCsv: String?,
            monthDaysCsv: String?,
            yearMonthsCsv: String? = null,
        ): RepeatSpec = RepeatSpec(
            years = years?.coerceAtLeast(0) ?: 0,
            months = months?.coerceAtLeast(0) ?: 0,
            days = days?.coerceAtLeast(0) ?: 0,
            weekdays = runCatching { parseWeekdays(weekdaysCsv) }.getOrDefault(emptySet()),
            monthDays = runCatching { parseMonthDays(monthDaysCsv) }.getOrDefault(emptySet()),
            yearMonths = runCatching { parseYearMonths(yearMonthsCsv) }.getOrDefault(emptySet()),
        )

        /**
         * 星期集合 → `MO,WE,FR`。**按 `DayOfWeek.value` 排序**，保证往返逐字节相同。
         *
         * 同时接受**中文**（`周一` / `星期一` / `一`）：手写 md 的人写的是中文，
         * 而这份文件是"全项目唯一可手编的格式"。
         * 只认一种写法时，错误信息只说"跟了不认识的星期"，
         * 不会告诉用户"周一和 MO 都行"——用户只会以为文件坏了。
         */
        fun parseWeekdays(csv: String?): Set<DayOfWeek> {
            if (csv.isNullOrBlank()) return emptySet()
            val out = LinkedHashSet<DayOfWeek>()
            for (raw in csv.split(',', '、')) {
                when (val tok = raw.trim().uppercase()) {
                    "MO" -> out += DayOfWeek.MONDAY
                    "TU" -> out += DayOfWeek.TUESDAY
                    "WE" -> out += DayOfWeek.WEDNESDAY
                    "TH" -> out += DayOfWeek.THURSDAY
                    "FR" -> out += DayOfWeek.FRIDAY
                    "SA" -> out += DayOfWeek.SATURDAY
                    "SU", "日", "天" -> out += DayOfWeek.SUNDAY
                    // 中文只在这里出现：`uppercase()` 对中文是恒等的，所以按原文匹配
                    "周一", "星期一", "一" -> out += DayOfWeek.MONDAY
                    "周二", "星期二", "二" -> out += DayOfWeek.TUESDAY
                    "周三", "星期三", "三" -> out += DayOfWeek.WEDNESDAY
                    "周四", "星期四", "四" -> out += DayOfWeek.THURSDAY
                    "周五", "星期五", "五" -> out += DayOfWeek.FRIDAY
                    "周六", "星期六", "六" -> out += DayOfWeek.SATURDAY
                    else -> if (tok.isNotEmpty()) throw IllegalArgumentException(
                        "重复星期 '$raw' 不认识（可用：MO..SU 或 周一..周日）"
                    )
                }
            }
            return out
        }

        /** `1,15`（顿号也收）→ {1, 15}。越界的抛异常而不是跳过。 */
        fun parseMonthDays(csv: String?): Set<Int> {
            if (csv.isNullOrBlank()) return emptySet()
            val out = LinkedHashSet<Int>()
            for (raw in csv.split(',', '、')) {
                val v = raw.trim().removeSuffix("号").trim().toIntOrNull()
                    ?: throw IllegalArgumentException("重复几号 '$raw' 不是数字（应为 1..31）")
                if (v !in 1..31) throw IllegalArgumentException("重复几号必须在 1..31，收到 $v")
                out += v
            }
            return out
        }

        fun parseYearMonths(csv: String?): Set<Int> {
            if (csv.isNullOrBlank()) return emptySet()
            val out = LinkedHashSet<Int>()
            for (raw in csv.split(',', '、')) {
                val month = raw.trim().removeSuffix("月").trim().toIntOrNull()
                    ?: throw IllegalArgumentException("重复月份 '$raw' 不是数字（应为 1..12）")
                if (month !in 1..12) {
                    throw IllegalArgumentException("重复月份必须在 1..12，收到 $month")
                }
                out += month
            }
            return out
        }

        /** 星期集合 → `MO,WE,FR`。**按 `DayOfWeek.value` 排序**，保证往返逐字节相同。 */
        fun weekdaysCsv(days: Set<DayOfWeek>): String =
            days.sortedBy { it.value }.joinToString(",") {
                when (it) {
                    DayOfWeek.MONDAY -> "MO"; DayOfWeek.TUESDAY -> "TU"
                    DayOfWeek.WEDNESDAY -> "WE"; DayOfWeek.THURSDAY -> "TH"
                    DayOfWeek.FRIDAY -> "FR"; DayOfWeek.SATURDAY -> "SA"
                    DayOfWeek.SUNDAY -> "SU"
                }
            }

        /** 月号集合 → `1,15`。同样排序，保证往返稳定。 */
        fun monthDaysCsv(days: Set<Int>): String = days.sorted().joinToString(",")

        fun yearMonthsCsv(months: Set<Int>): String = months.sorted().joinToString(",")
    }

    /**
     * 这一天是否命中。**并集语义**：三段间隔与两个选择器，命中任意一条即成立。
     *
     * 短月没有该日 → **跳过，不回退到月末**。用户设的是「每月 31 号」，
     * 2 月就该没有——回退到 28 号会让它变成另一件事。
     */
    fun matches(anchor: LocalDate, candidate: LocalDate): Boolean {
        if (candidate.isBefore(anchor)) return false
        if (weekdays.isNotEmpty() && candidate.dayOfWeek in weekdays) return true
        if (yearMonths.isEmpty() && monthDays.isNotEmpty() && candidate.dayOfMonth in monthDays) return true

        if (days > 0) {
            val delta = candidate.toEpochDay() - anchor.toEpochDay()
            if (delta % days == 0L) return true
        }
        if (months > 0) {
            val deltaMonths = (candidate.year - anchor.year) * 12 + (candidate.monthValue - anchor.monthValue)
            if (deltaMonths >= 0 && deltaMonths % months == 0 &&
                candidate.dayOfMonth == anchor.dayOfMonth
            ) {
                return true
            }
        }
        if (years > 0) {
            val deltaYears = candidate.year - anchor.year
            if (deltaYears >= 0 && deltaYears % years == 0) {
                if (yearMonths.isEmpty() &&
                    candidate.monthValue == anchor.monthValue &&
                    candidate.dayOfMonth == anchor.dayOfMonth
                ) {
                    return true
                }
                if (yearMonths.isNotEmpty() &&
                    candidate.monthValue in yearMonths &&
                    (if (monthDays.isEmpty()) {
                        candidate.dayOfMonth == anchor.dayOfMonth
                    } else {
                        candidate.dayOfMonth in monthDays
                    })
                ) {
                    return true
                }
            }
        }
        return false
    }
}

/**
 * 壁钟时刻在时区中的落点。**DST 判定只有这一个出处**——
 * 展开时、注册闹钟时、判定时刻是否存在时都走它，三处各写一遍必然漂移。
 */
sealed interface WallTime {
    data class Ok(
        val zdt: ZonedDateTime,
        val isFold: Boolean,
        /**
         * DST 重叠时较晚那次候选。同一壁钟时刻对应**两个** UTC 瞬间（秋季回拨），
         * 两时刻都真实存在，必须**两次都注册**才能不丢提醒。
         * 非重叠时刻为 `null`。
         */
        val foldZdt: ZonedDateTime? = null,
    ) : WallTime

    /**
     * 该壁钟时刻**不存在**（夏令时春季跳跃）。
     * 此类实例 MUST be ignored，**且不计入 ordinal**。
     */
    data class Gap(val zdt: ZonedDateTime, val attempted: LocalDateTime) : WallTime
}

/**
 * 把壁钟时刻放进时区。
 *
 * `java.time` 的行为正好是我们想要的：
 * - 空档（gap）：`atZone` 会把时刻**前移**到下一段偏移，于是
 *   `zdt.toLocalDateTime() != 原时刻` —— 用这个差值判定 gap
 * - 重叠（fold）：返回两个候选，由调用方逐一注册。
 *   主值取**较早**那次（B98），这样"响一次"的默认行为就是响较早那次。
 */
fun resolveWall(ldt: LocalDateTime, zone: ZoneId): WallTime {
    val zdt = ldt.atZone(zone)
    if (zdt.toLocalDateTime() != ldt) return WallTime.Gap(zdt, ldt)
    val offsets = zone.rules.getValidOffsets(ldt)
    if (offsets.size <= 1) return WallTime.Ok(zdt, false)
    val later = ZonedDateTime.of(ldt, offsets[1])
    return WallTime.Ok(zdt, true, later)
}

/**
 * 按 [RepeatSpec] 展开候选。**返回壁钟 [LocalDateTime] 序列**（还没落时区），
 * DST 判定交给 [resolveWall]。
 *
 * ### 为什么逐日推进而不是"按频率跳"
 *
 * 频率只有三种（年 / 月 / 天）加两个选择器，任何一种"跳"写法都要单独处理
 * 起点对齐、短月、跨年。逐日推进只有一条判定（[RepeatSpec.matches]），
 * 正确性靠一处而不是三处——而且并集场景下"跳"根本无从谈起。
 *
 * 代价是"每月 1 号"要扫 30 次。扫描上限因此取 `limit * 366` 天并设硬顶：
 * [SchedulePlanner] 实际只需要**下一个**实例（`limit` 通常是 1），
 * 冷对账也只覆盖 7 天前瞻，所以这个上限永远碰不到。
 *
 * @param startLocal 规则锚点（含）。早于它的日期不产生实例。
 * @param fromLocal 下界（含）。
 * @param limit 最多返回多少个候选。
 */
fun expandRepeat(
    spec: RepeatSpec,
    startLocal: LocalDateTime,
    fromLocal: LocalDateTime,
    limit: Int,
): List<LocalDateTime> {
    if (spec.isNone || limit <= 0) return emptyList()
    val time = startLocal.toLocalTime()
    val anchor = startLocal.toLocalDate()
    var day = if (fromLocal.toLocalDate() > anchor) fromLocal.toLocalDate() else anchor
    val out = ArrayList<LocalDateTime>(limit)
    // 硬顶：100 年。再稀疏的选择器（只按 2 月 29 日）也在这个范围内至少命中一次。
    val hardStop = day.plusYears(100)
    while (out.size < limit && !day.isAfter(hardStop)) {
        if (spec.matches(anchor, day)) {
            val t = LocalDateTime.of(day, time)
            if (t >= startLocal && t >= fromLocal) out += t
        }
        day = day.plusDays(1)
    }
    return out
}
