package cumulo.core.md

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import cumulo.core.scheduling.RepeatSpec
import java.time.DayOfWeek
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 手编 md 的**错误必须报错，且报在正确的位置**。
 *
 * ### 为什么"报得准"和"报得对"一样重要
 *
 * 这些文件是被人在记事本里改的。一个只说"格式错误"的解析器，
 * 用户改坏第三行之后不知道该看哪里，于是只能整份回滚；
 * 而"静默降级"更糟——它会把"日期"里的值读进"状态"列且不报错，
 * 导进去的库从此和界面显示对不上，且没有任何线索。
 *
 * 另外：**表头列序必须逐列核对**。少核对一列，"第 3 列"就会静默错位。
 */
class MdFormatTest {

    private fun tasks(body: String) = mapOf(
        Md.FileName.TASKS to """
            ---
            version: 2
            kind: tasks
            generated: 2026-10-04T21:30:00+08:00
            ---
            | 标题 | 日期 | 时间 | 状态 | 维度数值 | 父标题 |
            |---|---|---|---|---|---|
            $body
        """.trimIndent(),
    )

    private fun dimensions(body: String) = mapOf(
        Md.FileName.DIMENSIONS to """
            ---
            version: 2
            kind: dimensions
            ---
            | key | 名称 | 顺序 |
            |---|---|---|
            $body
        """.trimIndent(),
    )

    // ── 表头 ────────────────────────────────────────────────────────────────

    @Test
    fun `列序错乱即报错并指出第几列`() {
        // 日期与时间互换：若只按位置读，"2026-10-05" 会被当成 HH:mm，
        // 而"09:00" 会被当成日期。逐列核对必须在**导入前**发生，
        // 而且核对的是表头本身——不是等到第一行数据才发现列不对。
        val bad = mapOf(Md.FileName.TASKS to """
            ---
            version: 2
            kind: tasks
            generated: 2026-10-04T21:30:00+08:00
            ---
            | 标题 | 时间 | 日期 | 状态 | 维度数值 | 父标题 |
            |---|---|---|---|---|---|
            | 体检 | 2026-10-05 | 09:00 | 未完成 |  |  |
        """.trimIndent())
        val e = assertThrows(MdFormatException::class.java) { MdImporter.parse(bad) }
        assertTrue(e.message!!.contains("第 2 列"), "必须指出错的是哪一列：${e.message}")
        assertTrue(e.message!!.contains("日期"), "必须报出期望的列名：${e.message}")
    }

    @Test
    fun `少一列即报错`() {
        // 少一列意味着后面的列全部左移一格；若不核对，"颜色"里的内容会被读进"顺序"。
        val short = mapOf(Md.FileName.DIMENSIONS to """
            ---
            version: 2
            kind: dimensions
            ---
            | key | 名称 | 颜色 |
            |---|---|---|
        """.trimIndent())
        assertThrows(MdFormatException::class.java) { MdImporter.parse(short) }
    }

    @Test
    fun `完全缺文件不算错——用户可能只导出了一部分`() {
        // 中断一次导入去补一个缺文件，代价远大于"没有就没有"。
        val parsed = MdImporter.parse(emptyMap())
        assertEquals(0, parsed.itemCount)
        assertEquals(emptyList<String>(), parsed.problems)
    }

    // ── 日期 ────────────────────────────────────────────────────────────────

    @Test
    fun `形状不合法的日期被拒`() {
        val e = assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-1-4 | 09:00 | 未完成 |  |  |"))
        }
        assertTrue(e.message!!.contains("2026-1-4"), "错误信息里必须回显用户写的内容：${e.message}")
        assertTrue(e.message!!.contains("tasks.md"), "必须指明是哪个文件：${e.message}")
        assertTrue(e.message!!.contains("行"), "必须指明是第几行：${e.message}")
    }

    @Test
    fun `形状对但不存在的日子被拒`() {
        // 正则只管形状：`2026-13-40` 的形状完全合法，但它不是一个真实存在的日子。
        // 而本文件是要被**人手改**的，这类错误只会来自手改；一旦放行就会写进
        // `items.due_date`，而时间线按字符串排序，那天会变成一条永远匹配不到
        // 任何 occurrence 的孤儿记录，且之后再没有任何地方会拒绝它。
        for (bad in listOf("2026-13-40", "2026-02-30", "2026-00-10", "2026-10-00")) {
            assertThrows(MdFormatException::class.java) {
                MdImporter.parse(tasks("| 体检 | $bad | 09:00 | 未完成 |  |  |"))
            }
        }
        // 闰年 2 月 29 日在闰年合法、平年非法——这正是"形状校验"抓不到的那类。
        assertEquals(1, MdImporter.parse(tasks("| 体检 | 2024-02-29 | 09:00 | 未完成 |  |  |")).tasks.size)
        assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-02-29 | 09:00 | 未完成 |  |  |"))
        }
    }

    // ── 时刻 ────────────────────────────────────────────────────────────────

    @Test
    fun `越界时刻被拒`() {
        assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-10-05 | 25:00 | 未完成 |  |  |"))
        }
        assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-10-05 | 09:61 | 未完成 |  |  |"))
        }
        assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-10-05 | 09:30:60 | 未完成 |  |  |"))
        }
        assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-10-05 | 9 | 未完成 |  |  |"))
        }
    }

    @Test
    fun `时刻留空表示待办而不是零点`() {
        // 00:00 是一个真实时刻；把"没填"读成 00:00 会让待办凭空出现在凌晨零点。
        assertNull(MdImporter.parse(tasks("| 交周报 |  |  | 未完成 |  |  |")).tasks.single().dueMinute)
        assertEquals(0, MdImporter.parse(tasks("| 零点 | 2026-10-05 | 00:00 | 未完成 |  |  |"))
            .tasks.single().dueMinute, "写了 00:00 就是真的零点")
        assertEquals(0, MdImporter.parse(tasks("| 零秒 | 2026-10-05 | 00:00:00 | 未完成 |  |  |"))
            .tasks.single().dueSecond, "HH:mm:ss 格式中的秒精度必须保留")
    }

    // ── 状态 / 数值 ────────────────────────────────────────────────────────

    @Test
    fun `非法维度 key 被拒`() {
        val e = assertThrows(MdFormatException::class.java) {
            MdImporter.parse(dimensions("| BODY | 体质 | 0 |"))
        }
        assertTrue(e.message!!.contains("BODY"), "错误信息里必须回显 key：${e.message}")
    }

    @Test
    fun `不认识的状态被拒并列出可用值`() {
        val e = assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-10-05 | 09:00 | 完成啦 |  |  |"))
        }
        assertTrue(e.message!!.contains("完成啦"), "必须回显用户写的内容：${e.message}")
        assertTrue(e.message!!.contains("未完成"), "必须告诉用户可以写什么：${e.message}")
    }

    @Test
    fun `数值不是数字时报出是哪个维度`() {
        val e = assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-10-05 | 09:00 | 未完成 | body=很多 |  |"))
        }
        assertTrue(e.message!!.contains("body"), "必须指出是哪个维度坏了：${e.message}")
    }

    @Test
    fun `维度数值缺等号即报错而不是静默跳过`() {
        // 静默跳过会让用户以为填上了：填了没生效，且没有任何线索。
        assertThrows(MdFormatException::class.java) {
            MdImporter.parse(tasks("| 体检 | 2026-10-05 | 09:00 | 未完成 | 体质3 |  |"))
        }
    }

    // ── 只报问题、不中断 ────────────────────────────────────────────────────

    @Test
    fun `重复标题只报 problem，不抛异常`() {
        // 中断一次导入去改个标题，代价远大于"按出现顺序配对"。
        val parsed = MdImporter.parse(tasks("""
            | 复盘 | 2026-10-05 | 09:00 | 未完成 |  |  |
            | 复盘 | 2026-10-06 | 09:00 | 未完成 |  |  |
        """.trimIndent()))
        assertEquals(2, parsed.tasks.size, "两条都必须进来")
        assertEquals(1, parsed.problems.size)
        assertTrue(parsed.problems.single().contains("复盘"), parsed.problems.single())
        assertTrue(parsed.problems.single().contains("2 次"), parsed.problems.single())
    }

    @Test
    fun `父标题不存在时报 problem 并按顶层处理`() {
        val parsed = MdImporter.parse(tasks("""
            | 交周报 | 2026-10-05 | 09:00 | 未完成 |  |  |
            | 买牛奶 | 2026-10-05 |  | 未完成 |  | 不存在的父 |
        """.trimIndent()))
        assertEquals(2, parsed.tasks.size)
        assertEquals(1, parsed.problems.size)
        assertTrue(parsed.problems.single().contains("不存在的父"), parsed.problems.single())
        assertTrue(parsed.problems.single().contains("独立任务"),
            "必须说明它被当成什么：${parsed.problems.single()}")
    }

    @Test
    fun `父标题重名时报 problem 而不是静默配错`() {
        // 「按出现顺序配对」在父标题本身重名时会配到错误的那一条，
        // 所以必须让用户看见，否则子任务会挂到别人的父行下。
        val parsed = MdImporter.parse(tasks("""
            | 复盘 | 2026-10-05 | 09:00 | 未完成 |  |  |
            | 复盘 | 2026-10-06 | 09:00 | 未完成 |  |  |
            | 小结 | 2026-10-07 |  | 未完成 |  | 复盘 |
        """.trimIndent()))
        assertEquals(3, parsed.tasks.size, "中断导入的代价远大于提示一条问题")
        assertTrue(parsed.problems.any { it.contains("复盘") }, parsed.problems.toString())
    }

    @Test
    fun `维度 key 重复只采用第一条并报 problem`() {
        val parsed = MdImporter.parse(dimensions("""
            | body | 体质 | 0 |
            | body | 身体 | 1 |
        """.trimIndent()))
        assertEquals(2, parsed.dimensions.size, "两条都在报告里")
        assertTrue(parsed.problems.any { it.contains("'body'") }, parsed.problems.toString())

        val (accepted, _) = MdImporter.toDimensions(parsed.dimensions, emptySet())
        assertEquals(1, accepted.size, "只采用第一条")
        assertEquals("体质", accepted.single().name)
    }

    @Test
    fun `已存在的维度按文件覆盖`() {
        // 需求原文：「导入同主键/名称覆盖而不增重复项」。
        // key 不动（它是 item_dimensions 的关联键），名称与顺序按文件生效——
        // 用户改完 md 再导回来，期望的是文件里的内容生效。
        val parsed = MdImporter.parse(dimensions("| body | 体质 | 0 |"))
        val (accepted, notes) = MdImporter.toDimensions(parsed.dimensions, setOf("body"))
        assertEquals(1, accepted.size, "同 key 也要返回——导入要覆盖它")
        assertEquals("体质", accepted.single().name)
        assertEquals(1, notes.size, "必须在报告里说清楚覆盖了哪个维度")
        assertTrue(notes.single().contains("body"), notes.single())
    }

// ── 重复规则（三列数字 + 两个选择器）────────────────────────────────────

    @Test
    fun `重复规则三列往返`() {
        // 默认 0 年 0 月 0 天 = 不重复。界面上的三个滚轮就是这三列。
        assertEquals(RepeatSpec.NONE, Md.decodeRepeat("0", "0", "0", "", "", "T"))
        assertTrue(Md.decodeRepeat("0", "0", "0", "", "", "T").isNone)

        assertEquals(RepeatSpec(days = 1), Md.decodeRepeat("0", "0", "1", "", "", "T"), "每天")
        assertEquals(RepeatSpec(days = 7), Md.decodeRepeat("0", "0", "7", "", "", "T"), "每周")
        assertEquals(RepeatSpec(months = 1), Md.decodeRepeat("0", "1", "0", "", "", "T"), "每月")
        assertEquals(RepeatSpec(years = 1), Md.decodeRepeat("1", "0", "0", "", "", "T"), "每年")

        // 空串 = 不启用该选择器，不是"匹配空集"
        assertEquals(RepeatSpec(days = 1), Md.decodeRepeat("", "", "1", "", "", "T"))
    }

    @Test
    fun `星期与几号两个选择器`() {
        val r = Md.decodeRepeat("0", "0", "0", "MO,WE,FR", "1,15", "T")
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), r.weekdays)
        assertEquals(setOf(1, 15), r.monthDays)

        // 导出必须按 DayOfWeek.value 排好序，否则往返文本会随集合迭代顺序漂移
        assertEquals("MO,WE,FR", RepeatSpec.weekdaysCsv(r.weekdays))
        assertEquals("1,15", RepeatSpec.monthDaysCsv(r.monthDays))
        assertEquals(
            r,
            Md.decodeRepeat("0", "0", "0", RepeatSpec.weekdaysCsv(r.weekdays), "1,15", "T"),
            "排序后的 csv 必须能原样读回",
        )
    }

    @Test
    fun `年重复月份按数字稳定往返`() {
        val spec = RepeatSpec(years = 1, monthDays = setOf(25), yearMonths = setOf(1, 12))
        assertEquals("1,12", RepeatSpec.yearMonthsCsv(spec.yearMonths))
        assertEquals(spec, Md.decodeRepeat("1", "0", "0", "", "25", "T", "1,12"))
    }

    @Test
    fun `并集能表达——每周一三五 且 每月 1 2 7 号`() {
        // RRULE 表达不了这个：FREQ 只能有一个，写成两条就得到两个独立规则，
        // 而两个规则的并集在 RRULE 里没有语法。
        // 三列数字 + 两个选择器的并集语义让它成为自然结果而不是特例。
        val r = Md.decodeRepeat("0", "0", "0", "MO,WE,FR", "1,2,7", "T")
        assertFalse(r.isNone)
        assertEquals(3, r.weekdays.size)
        assertEquals(setOf(1, 2, 7), r.monthDays)
    }

    @Test
    fun `三段间隔同时为正是合法的`() {
        // 「每 1 年 1 个月」在并集语义下等价于"每年且每月"，不是矛盾输入。
        assertEquals(RepeatSpec(years = 1, months = 1), Md.decodeRepeat("1", "1", "0", "", "", "T"))
    }

    @Test
    fun `非整数与负数被拒`() {
        assertThrows(MdFormatException::class.java) { Md.decodeRepeat("一", "0", "0", "", "", "T") }
        assertThrows(MdFormatException::class.java) { Md.decodeRepeat("0", "x", "0", "", "", "T") }
        assertThrows(MdFormatException::class.java) { Md.decodeRepeat("0", "0", "-1", "", "", "T") }
        assertThrows(MdFormatException::class.java) { Md.decodeRepeat("0", "0", "0", "XX", "", "T") }
        assertThrows(MdFormatException::class.java) { Md.decodeRepeat("0", "0", "0", "", "32", "T") }
    }

    @Test
    fun `中文星期与几号也能直接写进文件`() {
        // 手写 md 的人写的是中文星期，不是 MO,WE。顿号与半角逗号都收。
        val r = Md.decodeRepeat("0", "0", "0", "周一、周三", "1、15", "T")
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), r.weekdays)
        assertEquals(setOf(1, 15), r.monthDays)
    }

    @Test
    fun `describe 给界面一句人话`() {
        assertEquals("不重复", RepeatSpec.NONE.describe())
        assertTrue(RepeatSpec(days = 1).describe().contains("1 天"))
        assertTrue(RepeatSpec(months = 1).describe().contains("1 月"))
        assertTrue(RepeatSpec(years = 1).describe().contains("1 年"))
        assertTrue(
            RepeatSpec(weekdays = setOf(DayOfWeek.MONDAY)).describe().contains("周一"),
            "界面上的描述必须说人话，而不是 FREQ=WEEKLY",
        )
    }
}
