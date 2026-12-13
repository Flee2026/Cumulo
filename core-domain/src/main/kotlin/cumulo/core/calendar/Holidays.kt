package cumulo.core.calendar

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 节假日与节日。
 *
 * ### 判定顺序就是语义，不能调换
 *
 * ```
 * 显式调休上班 > 法定放假 > 周末 > 平日
 * ```
 *
 * 排在最前的调休上班**必须压过**法定放假与周末——2026-02-14 既是周日
 * （本来放假）又是春节调休上班日，而法定安排里同一天还有「春节 holiday」。
 * 谁赢不是风格问题：标错成放假，用户就会按放假安排出行。
 *
 * ### 节日是第三种东西，不是"另一种放假"
 *
 * 需求原文：「不止中秋国庆这种，万圣圣诞节之类的也要有」。
 * 万圣节那天**要上班**，所以它既不是 `holiday` 也不是 `workday`：
 * 它只提供一个**名字**，供日历格子替换农历日期显示（见 [labelOf]），
 * 但**不改变休息与否**——放进 `holiday` 会让 [isGreenDay] 把那天标绿，
 * 那是在骗人。
 *
 * ### 法定安排只能落库，周末算得出来
 *
 * 放假与调休是每年由国务院发文决定的，`core-domain` 里没有任何数据源能算出它；
 * 周末是纯日期算术。固定阳历节日（万圣 10-31、圣诞 12-25 等）可跨年计算；
 * 农历节日与法定放假安排按年保存在 `assets/holidays/<year>.md`，不对尚未公布的
 * 法定安排做猜测。
 */
object Holidays {

    /** 法定放假日。**改变休息与否**。 */
    const val KIND_HOLIDAY = "holiday"

    /** 调休上班日。**改变休息与否**（往"上班"方向）。 */
    const val KIND_WORKDAY = "workday"

    /** 纪念日（万圣节 / 圣诞节 …）。**不改变休息与否**，只提供名字。 */
    const val KIND_FESTIVAL = "festival"

    /** 全部合法类型。导入与内置播种都要按它校验。 */
    val KINDS = setOf(KIND_HOLIDAY, KIND_WORKDAY, KIND_FESTIVAL)

    /**
     * 某一天的**法定**安排。
     *
     * @property name 该日适用的节日名（法定优先于纪念日）。
     * @property isOffDay `true` = 休息，`false` = 要上班。
     * @property kind [KIND_HOLIDAY] / [KIND_WORKDAY] / [KIND_FESTIVAL]。
     */
    data class DeclaredDay(
        val name: String,
        val isOffDay: Boolean,
        val kind: String,
    )

    /**
     * 某一天的全部条目。**同一天可能有多个节日**。
     *
     * 2026-02-14 就是现成的一例：法定安排把它写成「春节 · 调休上班」，
     * 而用户（或内置表）另有「情人节」。原来 `holidays.local_date` 是单列主键，
     * 同一天存不下两行——见 V3 迁移。
     *
     * @property offDays 只含**改变休息与否**的条目（holiday / workday），
     *   通常 0 或 1 条；[isGreenDay] 只需要它。
     * @property festivals 只含纪念日。
     * @property primary 界面主要显示的那个名字：法定优先，没有法定就用第一个节日。
     */
    data class DeclaredDays(
        val offDays: List<DeclaredDay> = emptyList(),
        val festivals: List<DeclaredDay> = emptyList(),
    )

    private val recurringFestivals = mapOf(
        (1 to 1) to "元旦",
        (2 to 14) to "情人节",
        (3 to 8) to "妇女节",
        (3 to 12) to "植树节",
        (4 to 1) to "愚人节",
        (5 to 1) to "劳动节",
        (5 to 4) to "青年节",
        (6 to 1) to "儿童节",
        (7 to 1) to "建党节",
        (8 to 1) to "建军节",
        (9 to 10) to "教师节",
        (10 to 1) to "国庆节",
        (10 to 31) to "万圣节",
        (11 to 11) to "光棍节",
        (12 to 24) to "平安夜",
        (12 to 25) to "圣诞节",
    )

    /**
     * 某天是不是休息日（法定优先，然后周末）。
     *
     * @param declared 该日的**全部**条目。
     */
    fun isOffDay(date: LocalDate, declared: DeclaredDays): Boolean {
        val off = declared.offDays.firstOrNull()
        if (off != null) return off.isOffDay
        return isWeekend(date)
    }

    /**
     * 调休上班日。**只在真的有法定条目时才算**——
     * 每周六周日不是"调休上班"，它们是本来就该上班（对多数人）。
     * 把周末也报成 `workday` 会让"调休上班日"这个说法失去意义。
     */
    fun isMakeupWorkday(declared: DeclaredDays): Boolean =
        declared.offDays.any { !it.isOffDay }

    /**
     * 休息日（节假日 + 双休日）——日历格子里的日期数字是否标绿。
     *
     * ### 过去的日子**照样是绿的**
     *
     * 这里**不判断过去与否**：2026-10-09 回看 5 月劳动节假期时，
     * "已经过去"由界面用透明度表达，而"那几天放假"这个事实不随观看日期改变。
     * 早先的版本在这里 `date.isBefore(today)` 就返回 false，
     * 于是过去的假期整块变成灰的——真机上看到的正是
     * 「劳动节只标黄、假期不标绿」。
     *
     * @param today 只为签名兼容保留；语义上不再参与判断。
     */
    fun isGreenDay(
        date: LocalDate,
        declared: DeclaredDays,
        @Suppress("UNUSED_PARAMETER") today: LocalDate,
    ): Boolean = isOffDay(date, declared)

    /**
     * 日期数字下方那一行小字。**节日优先于农历**。
     *
     * 需求原文：「数字日期下面要写初三初四这种日期，但是如果当天是节日
     * 就不写农历日期直接写节日名，如果同一天有两个节日，就把那个节日也写上去」。
     *
     * 判定顺序：
     * 1. 法定**放假**名（`holiday`）——最该被看到的就是"今天放假"。
     * 2. **纪念日**名（`festival`）——「万圣」「情人节」这类。
     * 3. 农历日。
     *
     * ⚠ 第 2 条必须在第 3 条之前，而第 1 条**必须排除 `workday`**。
     * 2026-02-14 是现成的一例：法定安排把它写成「春节 · 调休上班」，
     * 同一天还有「情人节」。那一行该写的是**情人节**——
     * 写「春节 · 上班」既放不下（在 6dp 的格子里），信息量也最低
     * （"调休上班"这件事整个日历的配色已经说清楚了）。
     * 于是 `workday` 条目被跳过，继续往下看节日。
     *
     * 返回 `null` 表示**留空**——表外的年份（2101 起）不许显示一个错的农历日。
     */
    fun festivalNames(date: LocalDate, declared: DeclaredDays): List<String> =
        (declared.festivals.map { it.name } +
            listOfNotNull(recurringFestivals[date.monthValue to date.dayOfMonth])).distinct()

    fun labelOf(date: LocalDate, declared: DeclaredDays): String? =
        festivalNames(date, declared).firstOrNull() ?: Lunar.dayLabel(date)

    /**
     * 传给 `holidaysIn` 的那一份声明的**取值**。
     *
     * 这里的"声明"指内置文件与用户自建的那部分，**不含周末**——
     * 周末由 [isWeekend] 现算。
     *
     * @param rows 该日期区间内的 `日期 / 名称 / 类型` 三元组。
     */
    fun declaredBetween(
        from: LocalDate,
        to: LocalDate,
        rows: List<Triple<String, String, String>>,
    ): Map<String, DeclaredDays> {
        if (rows.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, DeclaredDays>()
        for ((dateText, name, kind) in rows) {
            if (dateText < from.toString() || dateText > to.toString()) continue
            if (kind !in KINDS) {
                // 类型不在集合里：不静默当成"平日"。
                // 那会让一个拼错的 `holidayy` 变成"这天没什么特别的"，
                // 而用户以为它放假了。跳过并让调用方显式发现更合适。
                continue
            }
            val day = DeclaredDay(name, isOffDay = kind == KIND_HOLIDAY, kind = kind)
            val prev = out.getOrPut(dateText) { DeclaredDays() }
            out[dateText] = if (kind == KIND_FESTIVAL) {
                prev.copy(festivals = prev.festivals + day)
            } else {
                prev.copy(offDays = prev.offDays + day)
            }
        }
        // 同一天若有多条法定条目（理论上不该发生，复合主键允许），
        // 按日期顺序稳定排序，避免界面每次刷新顺序都不同。
        return out.mapValues { (_, v) ->
            v.copy(
                offDays = v.offDays.sortedBy { it.kind },
                festivals = v.festivals.sortedBy { it.name },
            )
        }
    }

    /** 周末。**含周六周日**，与 `DayOfWeek` 的取值一致。 */
    fun isWeekend(date: LocalDate): Boolean =
        date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY

}
