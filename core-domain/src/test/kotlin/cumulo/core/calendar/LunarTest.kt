package cumulo.core.calendar

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * 农历表。**这张表的错误不会自己暴露，只会安静地错一年**，所以断言必须钉死。
 *
 * 三条断言分别对应三种失败方向：
 * 1. [锚点是真的] —— 用**真实日历事实**（春节/除夕/中秋/端午/闰六月）而不是自造值。
 *    自造值只能证明代码自洽，证明不了它对。
 * 2. [连续性] —— 农历日必须严格按 1..30 循环，跨月号时才回到 1。
 *    表里某一项多一位，那一年的所有日子会平移，而**不会有任何其他断言失败**
 *    ——除了这条。
 * 3. [年界] —— 春节必须落在 1/21–2/21，且必须真的落在**正月初一**。
 *    表头错位会立刻在这两条上越界。
 *
 * 锚点来自 `Intl`（ICU）中国农历逐日核对，生成与校验步骤写在
 * `Lunar.LUNAR_YEARS` 的 KDoc 里，可复现。
 */
class LunarTest {

    @Test
    fun `锚点是真的——春节除夕中秋端午与闰月`() {
        // 这些是**真实日历事实**，不是从表里反推的：
        // 2026 春节 2/17，除夕 2/16（腊月廿九），中秋 9/25（八月十五），
        // 端午 6/19（五月初五）；2025 有闰六月；2024 中秋 9/17。
        assertLunar(LocalDate.of(2026, 2, 17), 1, isLeap = false, day = 1)
        assertLunar(LocalDate.of(2026, 2, 16), 12, isLeap = false, day = 29)
        assertLunar(LocalDate.of(2026, 9, 25), 8, isLeap = false, day = 15)
        assertLunar(LocalDate.of(2026, 6, 19), 5, isLeap = false, day = 5)
        assertLunar(LocalDate.of(2025, 7, 25), 6, isLeap = true, day = 1)
        assertLunar(LocalDate.of(2025, 8, 23), 7, isLeap = false, day = 1)
        assertLunar(LocalDate.of(2024, 9, 17), 8, isLeap = false, day = 15)
        assertLunar(LocalDate.of(2020, 1, 25), 1, isLeap = false, day = 1)
        // 1949-10-01 = 八月初十（历史事实）
        assertLunar(LocalDate.of(1949, 10, 1), 8, isLeap = false, day = 10)
    }

    @Test
    fun `连续性——农历日严格按 1 到 30 循环，只有跨月号才回到 1`() {
        var d = LocalDate.of(1900, 1, 31)
        val end = LocalDate.of(2100, 12, 31)
        var prev = Lunar.of(d)!!
        var n = 0
        while (!d.isAfter(end)) {
            d = d.plusDays(1)
            val cur = Lunar.of(d) ?: break
            val sameMonth = cur.year == prev.year && cur.month == prev.month && cur.isLeap == prev.isLeap
            val expected = if (sameMonth) prev.day + 1 else 1
            assertEquals(expected, cur.day, "$d 的农历日跳号了（上一格 $prev）")
            assertTrue(cur.day in 1..30, "$d 的农历日越界：${cur.day}")
            prev = cur
            n++
        }
        assertTrue(n > 70000, "只覆盖了 $n 天，表不该这么短")
    }

    @Test
    fun `年界——春节必须落在 1月21日到2月21日之间，且必须是正月初一`() {
        var found = 0
        var d = LocalDate.of(1900, 1, 31)
        val end = LocalDate.of(2100, 12, 31)
        while (!d.isAfter(end)) {
            val l = Lunar.of(d) ?: break
            if (l.month == 1 && !l.isLeap && l.day == 1) {
                assertTrue(
                    d >= LocalDate.of(1900 + d.year - 1900, 1, 21) && d.monthValue <= 2,
                    "$d 是正月初一，但它不在 1/21–2/21 之间",
                )
                assertTrue(
                    d >= LocalDate.of(l.year, 1, 21) && d <= LocalDate.of(l.year, 2, 21),
                    "$d 是正月初一，但它越出了 1/21–2/21（表头可能错位）",
                )
                found++
            }
            d = d.plusDays(1)
        }
        assertEquals(201, found, "1900–2100 共 201 个春节年")
    }

    @Test
    fun `范围外返回 null 而不是猜一个`() {
        assertNull(Lunar.of(LocalDate.of(1899, 12, 31)), "表起点之前必须返回 null")
        assertNull(Lunar.dayLabel(LocalDate.of(2101, 1, 1)), "表终点之后必须返回 null")
        assertNull(Lunar.of(LocalDate.of(1900, 1, 30)), "表起点前一天必须返回 null")
    }

    @Test
    fun `dayLabel 给出日历格子要的那一行`() {
        assertEquals("初一", Lunar.dayLabel(LocalDate.of(2026, 2, 17)))
        assertEquals("廿九", Lunar.dayLabel(LocalDate.of(2026, 2, 16)))
        assertEquals("十五", Lunar.dayLabel(LocalDate.of(2026, 9, 25)))
        // 闰月标记必须能从数据模型读出来，否则"闰六月初一"和"七月初一"无法区分。
        val leap = Lunar.of(LocalDate.of(2025, 7, 25))!!
        assertEquals(6, leap.month)
        assertTrue(leap.isLeap)
        assertEquals("初一", Lunar.dayLabel(LocalDate.of(2025, 7, 25)), "格子里只放日，不放月")
    }

    private fun assertLunar(date: LocalDate, month: Int, isLeap: Boolean, day: Int) {
        val got = Lunar.of(date)
        assertNotNull(got, "$date 解析成了 null")
        assertEquals(month, got!!.month, "$date 的农历月不对")
        assertEquals(isLeap, got.isLeap, "$date 的闰月标记不对")
        assertEquals(day, got.day, "$date 的农历日不对（得到 $got）")
    }
}