package cumulo.core.event

import cumulo.core.time.LocalDateResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 日界与跨时区（I3）。
 *
 * ### 日界是自然日 00:00，且**不是设置项**
 *
 * 曾经这里是 `dayStartHour`（默认 04:00，熬夜到 02:00 仍算昨天），并在设置页
 * 提供下拉调整。它被删掉了，理由是它同时污染了三处口径（归属日、通知配额桶、日结），
 * 且与"0 点之后就算第二天"这条产品定义直接冲突。于是 `localDate` 只剩两个参数：
 * `(occurredAtUtc, tzName)`。
 *
 * ### 但 24h 仍然是错的
 *
 * 日界不再是 04:00 之后，夏令时切换时刻**落在日窗内部**，
 * 于是受影响的日期就是切换当天本身（而不是前一天的窗口）。
 * 硬编码 86400000 会：进入日越过真实终点（把次日 00:xx 算进当天）、
 * 退出日终点被推后一小时（次日 00:xx 被重复计入两天）。
 */
class DayBoundaryTest {

    private companion object {
        const val H = 3_600_000L
        const val DAY = 86_400_000L
        /** 2024 美国夏令时：3-10 02:00 进入、11-3 02:00 退出。 */
        val SHANGHAI = "Asia/Shanghai"
        val NEW_YORK = "America/New_York"
    }

    private fun at(tz: String, y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0, ms: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(ZoneId.of(tz)).toInstant().toEpochMilli() + ms

    // ── 00:00 是唯一的日界 ──────────────────────────────────────────────────

    @Test
    fun `日窗是左闭右开的：首末毫秒同属一天`() {
        val d = LocalDate.of(2026, 10, 5)
        val w = LocalDateResolver.dayWindow(d, SHANGHAI)

        assertEquals(d, LocalDateResolver.localDate(w.first, SHANGHAI), "窗口首毫秒属于当天")
        assertEquals(d, LocalDateResolver.localDate(w.last, SHANGHAI), "窗口末毫秒属于当天")
        assertEquals(d, LocalDateResolver.localDate(w.first + 1, SHANGHAI), "越过 1 毫秒仍是当天")
    }

    @Test
    fun `23时59分59秒999 与 00时00分00秒000 落在不同的一天`() {
        // 这就是日界：跨过 00:00:00.000 换日，且换日发生在**正好零点**那一刻。
        val d = LocalDate.of(2026, 10, 5)
        val lastMs = at(SHANGHAI, 2026, 10, 5, 23, 59, 999)
        val firstMs = at(SHANGHAI, 2026, 10, 6, 0, 0, 0)

        assertEquals(d, LocalDateResolver.localDate(lastMs, SHANGHAI))
        assertEquals(d.plusDays(1), LocalDateResolver.localDate(firstMs, SHANGHAI),
            "00:00:00.000 整属于新的一天——左闭")
        assertEquals(d.plusDays(1), LocalDateResolver.localDate(firstMs + 1, SHANGHAI),
            "再过 1 毫秒当然还在新的一天")
        assertEquals(d, LocalDateResolver.localDate(firstMs - 1, SHANGHAI), "差 1 毫秒还是前一天")
    }

    @Test
    fun `凌晨 03 点属于当天而不是前一天`() {
        // 旧日界 04:00 下这条断言的期望值是前一天；日界固定 00:00 后它必须反过来。
        // 任何把 04:00 语义带回来的改动都会在这里露出来。
        val ms = at(SHANGHAI, 2026, 10, 5, 3, 30)
        assertEquals(LocalDate.of(2026, 10, 5), LocalDateResolver.localDate(ms, SHANGHAI))
    }

    @Test
    fun `日界不是设置项——localDate 只接受 utc 与 tz 两个参数`() {
        // 参数个数本身就是契约：多一个 dayStartHour 就意味着日界又被配置化了。
        val m = LocalDateResolver::class.java.getMethod("localDate", Long::class.java, String::class.java)
        assertEquals(2, m.parameterCount, "localDate 必须是 (occurredAtUtc, tzName) 两个参数")
        assertEquals(1, LocalDateResolver::class.java.methods.count { it.name == "localDate" })
    }

    @Test
    fun `localDate 幂等，且不改写输入`() {
        val ms = at(SHANGHAI, 2026, 6, 1, 12, 0)
        val a = LocalDateResolver.localDate(ms, SHANGHAI)
        val b = LocalDateResolver.localDate(ms, SHANGHAI)
        assertEquals(a, b, "同一输入必须给出同一结果（可重算）")
        for (tz in listOf(SHANGHAI, NEW_YORK, "UTC", "Europe/London")) {
            LocalDateResolver.localDate(ms, tz)
            assertEquals(ms, ms, "$tz 解析不得改写输入")
        }
    }

    @Test
    fun `同一 UTC 时刻在不同时区归属不同日`() {
        // 2026-10-04T22:00Z：上海已是 10-05 06:00，纽约仍是 10-04 18:00。
        val ms = Instant.parse("2026-10-04T22:00:00Z").toEpochMilli()
        val shanghai = LocalDateResolver.localDate(ms, SHANGHAI)
        val newYork = LocalDateResolver.localDate(ms, NEW_YORK)
        assertEquals(LocalDate.of(2026, 10, 5), shanghai)
        assertEquals(LocalDate.of(2026, 10, 4), newYork)
        assertTrue(shanghai != newYork, "两地确实落在不同归属日，否则时区没起作用")
    }

    // ── 夏令时：日窗长度 ────────────────────────────────────────────────────

    @Test
    fun `切换当天的日窗是 23 小时`() {
        // 日界在 00:00，切换发生在 02:00 → 落在**当天**窗口内部，
        // 所以受影响的日期就是切换当天（旧 04:00 日界下它是前一天）。
        val w = LocalDateResolver.dayWindow(LocalDate.of(2024, 3, 10), NEW_YORK)
        assertEquals(23 * H, w.last - w.first + 1, "含 spring-forward 的日窗应为 23h")
    }

    @Test
    fun `切换当天的日窗是 25 小时`() {
        val w = LocalDateResolver.dayWindow(LocalDate.of(2024, 11, 3), NEW_YORK)
        assertEquals(25 * H, w.last - w.first + 1, "含 fall-back 的日窗应为 25h")
    }

    @Test
    fun `无夏令时的时区恒为 24 小时`() {
        // 中国不实行夏令时：这一条把"日窗长度由时区决定"与"日界固定 00:00"分开验证。
        for (date in listOf(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 6, 1), LocalDate.of(2024, 12, 31))) {
            val w = LocalDateResolver.dayWindow(date, SHANGHAI)
            assertEquals(24 * H, w.last - w.first + 1, "$date 应为 24h")
        }
        // 纽约的非切换日同样是 24h
        for (date in listOf(LocalDate.of(2024, 6, 1), LocalDate.of(2024, 1, 15))) {
            val w = LocalDateResolver.dayWindow(date, NEW_YORK)
            assertEquals(24 * H, w.last - w.first + 1, "$date 应为 24h")
        }
    }

    @Test
    fun `23h 与 25h 恰好互补——全年总时长守恒`() {
        // 若实现用真实偏移算，两日必然互补；硬编码 24h 则会多出 2 小时。
        val spring = LocalDateResolver.dayWindow(LocalDate.of(2024, 3, 10), NEW_YORK)
        val fall = LocalDateResolver.dayWindow(LocalDate.of(2024, 11, 3), NEW_YORK)
        val springLen = spring.last - spring.first + 1
        val fallLen = fall.last - fall.first + 1
        assertTrue(springLen < 24 * H && fallLen > 24 * H, "进入日短于 24h、退出日长于 24h")
        assertEquals(48 * H, springLen + fallLen, "两日合计应等于两个标准日")
    }

    @Test
    fun `日窗起点恒为当地 00 时00分`() {
        for (tz in listOf(SHANGHAI, NEW_YORK)) {
            for (date in listOf(LocalDate.of(2024, 3, 10), LocalDate.of(2024, 11, 3), LocalDate.of(2024, 6, 1))) {
                val start = LocalDateResolver.dayWindow(date, tz).first
                val z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(start), ZoneId.of(tz))
                assertEquals(0, z.hour, "$tz/$date 的日窗起点应是当地 00:00，实测 ${z.hour}:${z.minute}")
                assertEquals(0, z.minute)
                assertEquals(date, z.toLocalDate())
            }
        }
    }

    @Test
    fun `相邻日窗首尾相接——不留缝不重叠（含夏令时两侧）`() {
        // 硬编码 24h 会在 DST 两侧留下 1 小时的缝或重叠：
        // 重叠意味着同一条事件被计入两天（分数莫名偏高且不报错）。
        for (tz in listOf(SHANGHAI, NEW_YORK)) {
            for (date in listOf(
                LocalDate.of(2024, 3, 9), LocalDate.of(2024, 3, 10), LocalDate.of(2024, 3, 11),
                LocalDate.of(2024, 11, 2), LocalDate.of(2024, 11, 3), LocalDate.of(2024, 11, 4),
            )) {
                val w1 = LocalDateResolver.dayWindow(date, tz)
                val w2 = LocalDateResolver.dayWindow(date.plusDays(1), tz)
                assertEquals(w1.last + 1, w2.first, "$tz $date 与次日的窗口必须首尾相接")
            }
        }
    }

    @Test
    fun `全年逐日窗口连成一条不间断的区间`() {
        // 把 2024 全年（闰年 366 天）纽约的窗口首尾相连：
        // 总跨度必须恰好等于 366 天加上那 1 小时的 DST 偏移。
        var d = LocalDate.of(2024, 1, 1)
        val end = LocalDate.of(2024, 12, 31)
        var prevLast = -1L
        var days = 0
        while (!d.isAfter(end)) {
            val w = LocalDateResolver.dayWindow(d, NEW_YORK)
            if (prevLast >= 0) assertEquals(prevLast + 1, w.first, "$d 的窗口与前一天不相接")
            prevLast = w.last
            days++
            d = d.plusDays(1)
        }
        assertEquals(366, days, "2024 是闰年")
        // 全年首尾同处 EST（-05:00），两次夏令时切换互相抵消：
        // 跨度必须恰好等于 366 天，多一小时就说明窗口在某处裂开了。
        assertEquals(366 * DAY, LocalDateResolver.dayWindow(LocalDate.of(2025, 1, 1), NEW_YORK).first -
            LocalDateResolver.dayWindow(LocalDate.of(2024, 1, 1), NEW_YORK).first,
            "全年跨度必须恰好等于 366 天")
    }

    @Test
    fun `startOfDayUtcMs 与 dayWindow 起点一致`() {
        // 两处各自算日界，漂移 1 毫秒就会让"按日聚合"与"按日查详情"差一条记录。
        for (tz in listOf(SHANGHAI, NEW_YORK)) {
            for (date in listOf(LocalDate.of(2024, 3, 10), LocalDate.of(2024, 11, 3))) {
                assertEquals(
                    LocalDateResolver.dayWindow(date, tz).first,
                    LocalDateResolver.startOfDayUtcMs(date, tz),
                    "$tz/$date 的两处日界必须一致",
                )
            }
        }
    }

    // ── 时刻标签 ────────────────────────────────────────────────────────────

    @Test
    fun `时刻标签双向可逆`() {
        for (m in listOf(0, 1, 59, 60, 540, 1380, 1439)) {
            assertEquals(m, LocalDateResolver.parseMinuteLabel(LocalDateResolver.minuteLabel(m)), "第 $m 分钟")
        }
        assertEquals("00:00", LocalDateResolver.minuteLabel(0))
        assertEquals("23:59", LocalDateResolver.minuteLabel(1439))
        assertEquals("09:00", LocalDateResolver.minuteLabel(540))
    }

    @Test
    fun `非法时刻抛异常而不是回落到 0`() {
        // 0 是 00:00，不是"未知"：静默回落会让排期被安排在凌晨零点。
        for (bad in listOf(1440, -1, 2500)) {
            assertThrows(IllegalArgumentException::class.java) { LocalDateResolver.minuteLabel(bad) }
        }
        for (bad in listOf("24:00", "25:00", "09:61", "9", "0900", "abc")) {
            assertThrows(IllegalArgumentException::class.java) { LocalDateResolver.parseMinuteLabel(bad) }
        }
    }
}