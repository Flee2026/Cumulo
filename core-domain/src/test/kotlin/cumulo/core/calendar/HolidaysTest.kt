package cumulo.core.calendar

import cumulo.core.calendar.Holidays.DeclaredDay
import cumulo.core.calendar.Holidays.DeclaredDays
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 节假日判定。**这个类的全部内容就是那四行的优先级**。
 *
 * ```
 * 1. 调休上班日（workday）  ← 最高：周六但要上班，不能标绿
 * 2. 法定放假日（holiday）
 * 3. 周末（周六/周日）      ← 最低：算出来的，不需要数据
 * 4. 工作日
 * ```
 *
 * 第 1 条与第 3 条的顺序是**唯一容易写反的地方**，而写反的后果具体到一句话：
 * 用户在**要上班的周六**看到日历上标着"今天放假"。
 *
 * ### 本版新增的三条规则
 *
 * 1. **过去的日子也标绿**（2026-10-09 真机反馈：「像劳动节是会放假的，
 *    只标黄了节日但是没标绿劳动节假期」）。`isGreenDay` 因此不再看
 *    `today`——"已经过去"由界面用透明度表达，假期是事实，不随观看日期改变。
 *    `today` 参数保留只为兼容既有调用点。
 * 2. **纪念日（festival）不改变休息与否**。万圣节那天要上班，
 *    标绿就是在骗人；它只提供**名字**。
 * 3. **同一天可以有多个节日**（`DeclaredDays` 是列表而不是单值）。
 */
class HolidaysTest {

    /** 2026-10-03 是周六，2026-10-04 是周日——用真实日历，不手推星期。 */
    private val saturday = LocalDate.of(2026, 10, 3)
    private val sunday = LocalDate.of(2026, 10, 4)
    private val wednesday = LocalDate.of(2026, 10, 7)
    /**
     * 基准「今天」取 10/01。
     *
     * 它现在**不参与**绿色判定（见类注释第 1 条），只是所有断言的固定参照物：
     * 规则一旦重新依赖"今天是几号"，下面「过去的周末标绿」就会先红。
     */
    private val today = LocalDate.of(2026, 10, 1)

    private val none = DeclaredDays()

    private val offDay = DeclaredDays(offDays = listOf(DeclaredDay("国庆节", true, Holidays.KIND_HOLIDAY)))
    private val makeupWorkday =
        DeclaredDays(offDays = listOf(DeclaredDay("调休上班", false, Holidays.KIND_WORKDAY)))
    private val halloween =
        DeclaredDays(festivals = listOf(DeclaredDay("万圣节", false, Holidays.KIND_FESTIVAL)))

    @Test
    fun `测试基准日确实是周末与工作日`() {
        assertEquals(DayOfWeek.SATURDAY, saturday.dayOfWeek, "周六基准日选错了，后面的断言全部无意义")
        assertEquals(DayOfWeek.SUNDAY, sunday.dayOfWeek)
        assertEquals(DayOfWeek.WEDNESDAY, wednesday.dayOfWeek)
    }

    // ── 第 3 层：周末 ───────────────────────────────────────────────────────

    @Test
    fun `没有法定安排时周末标绿`() {
        assertTrue(Holidays.isGreenDay(saturday, none, today), "周六应标绿")
        assertTrue(Holidays.isGreenDay(sunday, none, today), "周日应标绿")
        assertTrue(Holidays.isOffDay(saturday, none))
    }

    @Test
    fun `没有法定安排时工作日不标绿`() {
        assertFalse(Holidays.isGreenDay(wednesday, none, today))
        assertFalse(Holidays.isOffDay(wednesday, none))
    }

    // ── 第 2 层：法定放假日 ─────────────────────────────────────────────────

    @Test
    fun `法定放假日标绿，且在周末上同样标绿`() {
        // 2026-10-01 是法定假日但不是周末——落在工作日上也必须标绿，
        // 否则"国庆放假但日历上一片白"会让用户以为没放假。
        val nationalDay = LocalDate.of(2026, 10, 1)
        assertEquals(DayOfWeek.THURSDAY, nationalDay.dayOfWeek)
        assertTrue(Holidays.isGreenDay(nationalDay, offDay, today))
        assertTrue(Holidays.isGreenDay(saturday, offDay, today), "法定假日与周末叠加时仍为休息")
    }

    // ── 第 1 层：调休上班日（本类的全部意义所在）──────────────────────────────

    @Test
    fun `调休上班日即使落在周六也不标绿`() {
        // 调休安排里"除夕前调休上班"这类日子在日历上**就是周六**。
        // 若按周末规则先判成休息，绿色圆点会让用户在要上班的当天看到"今天放假"。
        assertEquals(DayOfWeek.SATURDAY, saturday.dayOfWeek)
        assertFalse(
            Holidays.isGreenDay(saturday, makeupWorkday, today),
            "周六但要上班 → 绝不标绿；标绿就是在骗人",
        )
        assertTrue(Holidays.isMakeupWorkday(makeupWorkday))
    }

    @Test
    fun `法定记录压过周末——同一份数据三种判定的优先级是确定的`() {
        // 同一个周六在三种数据下的结果：差别只能来自 declared，不能来自星期。
        assertEquals(
            listOf(true, false, true),
            listOf(
                Holidays.isOffDay(saturday, none),
                Holidays.isOffDay(saturday, makeupWorkday),
                Holidays.isOffDay(saturday, offDay),
            ),
            "declared 存在时周末规则根本不参与判定",
        )
    }

    @Test
    fun `调休上班日落在工作日时也不标绿`() {
        assertFalse(Holidays.isGreenDay(wednesday, makeupWorkday, today))
        assertFalse(Holidays.isOffDay(wednesday, makeupWorkday), "调休上班日就是不上班")
        assertTrue(Holidays.isMakeupWorkday(makeupWorkday), "而它与普通工作日的区别恰恰在这里")
    }

    // ── 本版新增：过去的日子也标绿（只由界面压暗）──────────────────────────

    @Test
    fun `过去的周末照样标绿`() {
        val past = saturday.minusDays(7)
        // 需求（2026-10-09 真机反馈）：「像劳动节是会放假的，只标黄了节日但是没标绿
        // 劳动节假期」。过去的假期不再整块变灰——"已经过去"由界面用透明度说，
        // "那几天放假"这个事实不随观看日期改变。
        assertTrue(Holidays.isGreenDay(past, none, today), "过去的周末也是周末")
        assertTrue(Holidays.isOffDay(past, none))
    }

    @Test
    fun `过去的法定假日也照样标绿`() {
        val pastHoliday = LocalDate.of(2026, 10, 1)
        // 基准「今天」推到 10/07，这样国庆就真的成了过去的一天。
        val later = LocalDate.of(2026, 10, 7)
        assertTrue(
            Holidays.isGreenDay(pastHoliday, offDay, later),
            "10-07 回看 10-01：假期还是假期，只是暗一级",
        )
        assertTrue(Holidays.isOffDay(pastHoliday, offDay), "配色规则不许改事实")
    }

    // ── 本版新增：纪念日不改变休息与否 ───────────────────────────────────────

    @Test
    fun `纪念日不创造休息日`() {
        // 万圣节 2026 恰好是周六，所以它**是**休息日——但那是周六造成的，
        // 不是"万圣节"造成的。要证明后者，唯一的办法是挑一个**工作日**的节日：
        // 2027-12-25 圣诞节是周六，2026-12-25 圣诞节是**周五**。
        val christmas = LocalDate.of(2026, 12, 25)
        assertEquals(DayOfWeek.FRIDAY, christmas.dayOfWeek)
        val declared = DeclaredDays(festivals = listOf(DeclaredDay("圣诞节", false, Holidays.KIND_FESTIVAL)))
        assertFalse(Holidays.isOffDay(christmas, declared), "那天照常上班：纪念日不创造休息日")
        assertFalse(Holidays.isGreenDay(christmas, declared, today), "标绿就是在骗人")
        assertEquals("圣诞节", Holidays.labelOf(christmas, declared))
    }

    @Test
    fun `纪念日落在周末时标签是节日名`() {
        val halloweenDate = LocalDate.of(2026, 10, 31)
        assertEquals(DayOfWeek.SATURDAY, halloweenDate.dayOfWeek)
        assertTrue(Holidays.isOffDay(halloweenDate, halloween), "周六本来就休息")
        assertEquals("万圣节", Holidays.labelOf(halloweenDate, halloween), "标签是节日名，不是农历日")
    }

    @Test
    fun `纪念日落在工作日时不改休息与否`() {
        val christmas = LocalDate.of(2026, 12, 25)
        assertEquals(DayOfWeek.FRIDAY, christmas.dayOfWeek)
        val declared = DeclaredDays(festivals = listOf(DeclaredDay("圣诞节", false, Holidays.KIND_FESTIVAL)))
        assertFalse(Holidays.isOffDay(christmas, declared), "圣诞节不是法定假日，那天照常上班")
        assertEquals("圣诞节", Holidays.labelOf(christmas, declared))
    }

    // ── 本版新增：同一天两个节日 ─────────────────────────────────────────────

    @Test
    fun `同一天两个节日都被收集到`() {
        // 2026-02-14 是真实存在的这一天：既是春节调休上班日，也是情人节。
        val rows = listOf(
            Triple("2026-02-14", "春节", Holidays.KIND_WORKDAY),
            Triple("2026-02-14", "情人节", Holidays.KIND_FESTIVAL),
        )
        val declared = Holidays.declaredBetween(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28), rows)
        val day = declared.getValue("2026-02-14")
        assertEquals(listOf("春节"), day.offDays.map { it.name })
        assertEquals(listOf("情人节"), day.festivals.map { it.name })
        // 法定安排是"调休上班"，所以被跳过 —— 那一行该写的是**情人节**。
        // 写「春节 · 上班」既放不下（在 6dp 的格子里），信息量也最低。
        assertEquals("情人节", Holidays.labelOf(LocalDate.of(2026, 2, 14), day))
        // 日期标签只来自实际节日条目；假期范围内其它日期仍显示农历。
        val onlyHoliday = DeclaredDays(
            offDays = listOf(DeclaredDay("春节", true, Holidays.KIND_HOLIDAY)),
            festivals = listOf(DeclaredDay("情人节", false, Holidays.KIND_FESTIVAL)),
        )
        assertEquals("情人节", Holidays.labelOf(LocalDate.of(2026, 2, 17), onlyHoliday))
        // 而它是调休上班日，绝不标绿。
        assertFalse(Holidays.isGreenDay(LocalDate.of(2026, 2, 14), day, today))
    }

    @Test
    fun `declaredBetween 只取区间内且丢弃未知类型`() {
        val rows = listOf(
            Triple("2026-01-01", "元旦", Holidays.KIND_HOLIDAY),
            Triple("2026-12-31", "跨年", Holidays.KIND_HOLIDAY),
            Triple("2026-06-01", "拼错的类型", "holidy"),
        )
        val declared = Holidays.declaredBetween(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 30), rows)
        assertEquals(setOf("2026-01-01"), declared.keys, "区间外的与类型不认的都不该进来")
    }

    // ── labelOf ────────────────────────────────────────────────────────────

    @Test
    fun `只在节日当天展示节日名称，否则展示农历日`() {
        assertEquals(Lunar.dayLabel(saturday), Holidays.labelOf(saturday, offDay))
        assertEquals(Lunar.dayLabel(saturday), Holidays.labelOf(saturday, makeupWorkday))
        assertEquals(Lunar.dayLabel(wednesday), Holidays.labelOf(wednesday, none))
        assertEquals("万圣节", Holidays.labelOf(saturday, halloween))
    }

    @Test
    fun `固定日期节日会跨年份显示`() {
        assertEquals("万圣节", Holidays.labelOf(LocalDate.of(2028, 10, 31), none))
        assertEquals("圣诞节", Holidays.labelOf(LocalDate.of(2029, 12, 25), none))
        // 国庆节是固定阳历节日，跨年份同样只由 10-01 这一天给出名字
        assertEquals("国庆节", Holidays.labelOf(LocalDate.of(2028, 10, 1), none))
        assertEquals("元旦", Holidays.labelOf(LocalDate.of(2028, 1, 1), none))
    }

    // ── 本版新增：国庆当天标节日名，假期其余各日仍是农历 ──────────────────

    /**
     * 需求原文：「国庆假期 2–7 日和周末不是节日，仍显示农历而非『国庆节』/『周末』；
     * 仅 10 月 1 日标国庆节」。
     *
     * 所以 10-01 的数据里**同时**有 `holiday` 与 `festival` 两行
     * （与元旦 / 劳动节同一形状），而 10-02…10-07 只有 `holiday`——
     * 它们的名字是「国庆假期」，那是**放假状态**的名字，不是节日名。
     */
    @Test
    fun `国庆当天是节日名，假期其余各日仍显示农历`() {
        val oct1 = DeclaredDays(
            offDays = listOf(DeclaredDay("国庆节", true, Holidays.KIND_HOLIDAY)),
            festivals = listOf(DeclaredDay("国庆节", false, Holidays.KIND_FESTIVAL)),
        )
        val nationalDay = LocalDate.of(2026, 10, 1)
        assertEquals("国庆节", Holidays.labelOf(nationalDay, oct1))
        assertTrue(Holidays.isGreenDay(nationalDay, oct1, today), "国庆当天仍是休息日")
        // 假期里的周六：休息 + 农历标签，而不是「国庆假期」
        val oct3 = DeclaredDays(offDays = listOf(DeclaredDay("国庆假期", true, Holidays.KIND_HOLIDAY)))
        assertEquals(Lunar.dayLabel(saturday), Holidays.labelOf(saturday, oct3))
        assertTrue(Holidays.isGreenDay(saturday, oct3, today), "假期里的周六仍是休息日")
    }

    @Test
    fun `没有法定安排的年份不外推放假`() {
        // 2027 年的放假安排国务院尚未发文：10-01 那天**不是**法定假日。
        // 标绿或写「国庆节 · 放假」都是在替一份还不存在的文件做决定。
        val y2027 = LocalDate.of(2027, 10, 1)
        assertEquals(DayOfWeek.FRIDAY, y2027.dayOfWeek)
        assertFalse(Holidays.isOffDay(y2027, none), "没有发文的那一年，10-01 照常上班")
        assertFalse(Holidays.isGreenDay(y2027, none, y2027))
        // 但节日名是固定日期的，跨年份照常显示
        assertEquals("国庆节", Holidays.labelOf(y2027, none))
    }

    @Test
    fun `多个节日逐个显示且法定假期名称不会铺满假期`() {
        val date = LocalDate.of(2026, 2, 15)
        val declared = DeclaredDays(
            offDays = listOf(DeclaredDay("调休上班", false, Holidays.KIND_WORKDAY)),
            festivals = listOf(DeclaredDay("情人节", false, Holidays.KIND_FESTIVAL)),
        )
        assertEquals(listOf("情人节"), Holidays.festivalNames(date, declared))
        assertEquals(listOf("国庆节", "纪念日"), Holidays.festivalNames(
            date,
            DeclaredDays(
                offDays = listOf(DeclaredDay("国庆节", true, Holidays.KIND_HOLIDAY)),
                festivals = listOf(
                    DeclaredDay("国庆节", false, Holidays.KIND_FESTIVAL),
                    DeclaredDay("纪念日", false, Holidays.KIND_FESTIVAL),
                ),
            ),
        ))
    }

    @Test
    fun `标签绝不为空串`() {
        // 空格子会被读成"这天没有安排"。表外的年份（2101 起）返回 null 是另一回事，
        // 但表内每一天都必须有标签。
        var d = LocalDate.of(2026, 1, 1)
        val end = LocalDate.of(2026, 12, 31)
        var n = 0
        while (!d.isAfter(end)) {
            val label = Holidays.labelOf(d, none)
            assertTrue(label != null && label.isNotBlank(), "$d 的标签为空")
            n++
            d = d.plusDays(1)
        }
        assertEquals(365, n, "2026 不是闰年，应有 365 天")
    }

    @Test
    fun `标签与绿点由同一个 isOffDay 派生`() {
        // 任何只改了其中一个分支的改动，都会让日历出现
        // "写着节日名却标绿"或"该标绿却写着农历"的格子。
        for ((d, declared, why) in listOf(
            Triple(saturday, none, "周六"),
            Triple(sunday, none, "周日"),
            Triple(wednesday, none, "工作日"),
            Triple(saturday, offDay, "周末+法定假日"),
            Triple(saturday, makeupWorkday, "周末+调休上班"),
            Triple(saturday, halloween, "周末+纪念日"),
        )) {
            assertEquals(Holidays.isOffDay(d, declared), Holidays.isGreenDay(d, declared, today), "$why 的绿点与事实不符")
        }
    }

    @Test
    fun `绿点在全年逐日判定下无分歧`() {
        // 穷举 2026 全年，用于捕捉"某个星期几被写错"的分支漏洞。
        var d = LocalDate.of(2026, 1, 1)
        val end = LocalDate.of(2026, 12, 31)
        var n = 0
        while (!d.isAfter(end)) {
            val green = Holidays.isGreenDay(d, none, LocalDate.of(2026, 1, 1))
            assertEquals(Holidays.isWeekend(d), green, "$d 的周末判定与绿点不一致")
            n++
            d = d.plusDays(1)
        }
        assertEquals(365, n, "2026 不是闰年，应有 365 天")
    }
}