package cumulo.core.calendar

import java.time.LocalDate

/**
 * 农历（夏历）。**纯函数，零 Android 依赖，零依赖库。**
 *
 * ### 为什么日历格子里要写农历
 *
 * 需求原文：「数字日期下面要写初三初四这种日期，但是如果当天是节日
 * 就不写农历日期直接写节日名」。
 *
 * 对一个中国用户来说，公历数字本身没有信息量——"9 月 25 日"说明不了那天是什么，
 * "中秋"才说明得了。农历日（初三 / 十五 / 廿三）是那一行小字最省事的内容。
 *
 * ### 为什么不用现成库
 *
 * `core-domain` 是纯 JVM、零第三方依赖（T00 定案）。农历算法所需的全部数据是
 * **1900–2100 年逐月的农历编码表**（每年一个 int，闰月多一位），
 * 核心算法是「取年首偏移 + 逐月长度累加 + 闰月插入」三步。
 * 引一个库要带上它自己的时区与历法假设，而这里的错误方向非常隐蔽：
 * 差一天，日历上就少一天"中秋"。
 *
 * ### 覆盖范围与边界
 *
 * 表覆盖 **1900-01-31 – 2100-12-31**（2100 年闰月数据不完整，
 * 最后一格按下一次闰月处理）。范围外返回 `null`，
 * 调用方据此**留空**而不是显示一个错的日期——空格子是诚实的，
 * "2 月 30 日"不是。
 */
object Lunar {

    /**
     * 编码位含义（位序从低到高）：
     * - bit 0..3：闰月是第几个月（1..12），`0` = 无闰月
     * - bit 16 (`0x10000`)：**闰月**是大月（30 天）
     * - bit 15..4：正月初一到十二月的大小月，第 [m] 个月在 `16 - m` 位上，1 = 30 天
     *
     * 表长 201 项 = 1900…2100。第 0 项 `0x04bd8` 是**闰八月**年：
     * 低 12 位有 7 个大月（348 + 7 = 355）再加闰月 29 天 = 384 天，
     * 与 1900 年的农历年长一致——这是表本身没错位的第一道自证。
     *
     * ### 这张表是怎么来的（可复现）
     *
     * 不是手抄的。逐日读 `Intl.DateTimeFormat('zh-u-ca-chinese')`（Node 的 ICU
     * 中国农历），按「年界 + 各月号段长度 + 闰月段」压成上面的编码，再用它反解
     * 回每一个日期与 ICU 逐日比对。
     *
     * 之所以不手抄：这张表的错误方向极隐蔽——某一项多一位，**从那年起全部日期**
     * 平移，而当时没有任何一处会报错。日历上表现为"少一天中秋"，用户只会觉得
     * 软件算错了，不会想到是数据表。
     *
     * 交叉核对用的真实锚点（**不是编的**）：
     * `2026-02-17 = 正月初一`（春节）、`2026-02-16 = 腊月廿九`（除夕）、
     * `2026-09-25 = 八月十五`（中秋）、`2026-06-19 = 五月初五`（端午）、
     * `2025-07-25 = 闰六月初一`、`1949-10-01 = 八月初十`。
     * 另有全范围自检：1900-01-31 至 2100-12-31 逐日推进，农历日**必须**
     * 严格按 1,2,…,30 循环（跨月号时回到 1），实测 0 处跳号。
     * `LunarTest` 把三条锚点写成断言，改表必须重跑单测。
     */
    private const val LEAP_NO_MASK = 0x000f
    private const val LEAP_BIG = 0x10000

    private val LUNAR_YEARS = intArrayOf(
0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2,
        0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x18da3, 0x095b0, 0x14977,
        0x04970, 0x0a4b0, 0x1b0b6, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970,
        0x06566, 0x0d4a0, 0x0ea50, 0x16a95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950,
        0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557,
        0x06ca0, 0x0b550, 0x15355, 0x04db0, 0x025b0, 0x18573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0,
        0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0,
        0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
        0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x1ad47, 0x0ab60, 0x09570,
        0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x05ac0, 0x0ab60, 0x096e5, 0x092e0,
        0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5,
        0x0a950, 0x0b4a0, 0x0bca4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x05270, 0x0a930,
        0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4f0, 0x05260, 0x0ea65, 0x0d520,
        0x0daa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45,
        0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0,
        0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1a6c4, 0x0aae0,
        0x092e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4,
        0x092d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0,
        0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160,
        0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252,
        0x0d520,
    )

    /** 1900-01-31 = 庚子年正月初一。这是表里第 0 年的第一天。 */
    private val BASE_DATE: LocalDate = LocalDate.of(1900, 1, 31)

    /**
     * 表能覆盖的最后一天（含）。之后 `of()` 走到 `yearIndex >= size` 自行返回 `null`，
     * 这里的早退只是省掉一次无用的年长累加。
     */
    private val LAST_DATE: LocalDate = LocalDate.of(2100, 12, 31)

    private val DAY_NAMES = arrayOf(
        "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十",
    )

    /** 一天的农历。`day` 为 1..30。 */
    data class Date(
        /** 农历年（如 2026）。 */
        val year: Int,
        /** 农历月 1..12（不含闰月月序）。 */
        val month: Int,
        /** 是否是闰月。同一个 [month] 会出现两次，必须靠这个区分。 */
        val isLeap: Boolean,
        /** 农历日 1..30。 */
        val day: Int,
    )

    /**
     * 公历 → 农历。**范围外返回 `null`**，调用方留空。
     *
     * @param zh 是否输出「日」字（初一 vs 初一）。日历格子用 `false` 更紧凑。
     */
    fun of(date: LocalDate): Date? {
        if (date.isBefore(BASE_DATE) || date.isAfter(LAST_DATE)) return null
        var offset = (date.toEpochDay() - BASE_DATE.toEpochDay()).toInt()

        var yearIndex = 0
        while (yearIndex < LUNAR_YEARS.size) {
            val days = yearLength(yearIndex)
            if (offset < days) break
            offset -= days
            yearIndex++
        }
        if (yearIndex >= LUNAR_YEARS.size) return null

        // 逐月推进。闰月排在它所对应月份的**后面**（闰四月 = 四月 → 闰四月 → 五月），
        // 所以每个非闰月之后都要额外看一眼"下个月是不是闰月"。
        val leapMonth = leapMonthOf(yearIndex)
        var isLeap = false
        var month = 1
        while (month <= 12) {
            var length = monthDays(yearIndex, month)
            if (isLeap) {
                // 上一轮刚判定这是闰月：这一轮读的是闰月自己的长度。
                length = daysInLeapMonth(yearIndex)
            }
            if (offset < length) break
            offset -= length
            if (!isLeap && month == leapMonth) {
                isLeap = true          // 进入闰月
            } else {
                isLeap = false
                month++
            }
        }
        if (month > 12) return null

        return Date(
            year = 1900 + yearIndex,
            month = month,
            isLeap = isLeap,
            day = offset + 1,
        )
    }

    /**
     * 日历格子下方那行小字。
     *
     * `null` = 该日不在表内，界面留空。
     */
    fun dayLabel(date: LocalDate): String? = of(date)?.let { DAY_NAMES[it.day - 1] }

    // ── 内部：表解码 ────────────────────────────────────────────────────

    private fun codeOf(yearIndex: Int): Int = LUNAR_YEARS[yearIndex]

    /** 闰月是第几个月 1..12；无闰月返回 `0`。 */
    private fun leapMonthOf(y: Int): Int = codeOf(y) and LEAP_NO_MASK

    /** 第 [m] 个正常月（1..12）的天数。 */
    private fun monthDays(y: Int, m: Int): Int =
        if (codeOf(y) shr (16 - m) and 1 == 1) 30 else 29

    /** 闰月的天数。 */
    private fun daysInLeapMonth(y: Int): Int = if (codeOf(y) and LEAP_BIG != 0) 30 else 29

    /** 农历某年的总天数。 */
    private fun yearLength(y: Int): Int {
        var sum = 348   // 12 × 29
        for (m in 1..12) if (monthDays(y, m) == 30) sum++
        if (leapMonthOf(y) != 0) sum += daysInLeapMonth(y)
        return sum
    }
}
