package cumulo.core.md

import cumulo.core.model.Dimension
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.RepeatSpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.DayOfWeek

/**
 * Markdown 导出 → 导入 → 再导出，**两次产物必须逐字节相同**。
 *
 * ### 这条保证为什么重要
 *
 * 维度数值会被写进事件行（不可变）、导出成 md、再导入回库。若导出顺序依赖
 * map 的遍历顺序或 id 的分配顺序，那么"同一份数据"在重算与增量两条路径上
 * 会得到**不同的字节**，于是任何按字节比对幂等键、校验和或"有没有被改过"
 * 的机制都会误判成"数据变了"。排序与合成 id 把这件事变成不可能——
 * 而它必须由一条测试钉住，否则迟早有人加一句 `ORDER BY` 就把它破坏掉。
 *
 * `generated` 固定为常量：它是**唯一**允许随时间变化的字段，
 * 一旦它也参与比较，这条测试就变成薛定谔的绿。
 */
class MdRoundTripTest {

    private val generated = "2026-10-04T21:30:00+08:00"

    /** 一行：`Item` 与它携带的维度数值。 */
    private data class Row(val item: Item, val values: Map<String, Double>)

    private fun row(
        id: String, kind: ItemKind, subtype: TaskSubtype?, title: String, createdAt: Long,
        status: ItemStatus = ItemStatus.PENDING, dueDate: String? = null, minute: Int? = null,
        second: Int? = minute?.let { 0 }, parentId: String? = null, values: Map<String, Double> = linkedMapOf(),
    ) = Row(
        Item(
            id = id, kind = kind, taskSubtype = subtype, title = title, status = status,
            dueDate = dueDate, dueMinute = minute, dueSecond = second, parentId = parentId,
            createdAt = createdAt, updatedAt = createdAt,
        ),
        values,
    )

    private val dimensions = listOf(
        Dimension("body", "体质", 0),
        Dimension("mind", "心智", 1),
        Dimension("emo", "情绪", 2),
        Dimension("act", "行动", 3),
        Dimension("lang", "语言", 4),
    )

    private val habitRows = listOf(
        row("hab000", ItemKind.TASK, TaskSubtype.HABIT, "早睡", 1_000L,
            minute = 1380, values = linkedMapOf("body" to 3.0, "mind" to 1.5)),
        row("hab001", ItemKind.TASK, TaskSubtype.HABIT, "每周复盘", 2_000L,
            status = ItemStatus.DONE, minute = 540, values = linkedMapOf("mind" to 2.0)),
        row("hab002", ItemKind.TASK, TaskSubtype.HABIT, "喝水", 3_000L),
        row("hab003", ItemKind.TASK, TaskSubtype.HABIT, "复合重复规则", 4_000L),
        row("hab004", ItemKind.TASK, TaskSubtype.HABIT, "年末回顾", 5_000L),
    )

    /**
     * 与 [habitRows] **一一对应**的重复规则：早睡每天、每周复盘每周一三、
     * 喝水每月 15 号、复合规则并集（每周五 **且** 每月 1 2 7 号）和年重复。
     *
     * 各种形态都覆盖——往返测试的价值就在于"全部形态都试过"，
     * 只挑好用的那几种等于没测。最后一条刻意选了 RRULE **结构上表达不了**的
     * 那一类：FREQ 只能有一个，两个规则的并集在 RRULE 里没有语法。
     */
    private val habitRules = listOf(
        RepeatSpec(days = 1),
        RepeatSpec(days = 7, weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)),
        RepeatSpec(months = 1, monthDays = setOf(15)),
        RepeatSpec(weekdays = setOf(DayOfWeek.FRIDAY), monthDays = setOf(1, 2, 7)),
        RepeatSpec(years = 1, monthDays = setOf(25), yearMonths = setOf(1, 12)),
    )

    private val taskRows = listOf(
        row("tsk000", ItemKind.TASK, TaskSubtype.TODO, "体检", 4_000L,
            dueDate = "2026-10-05", minute = 900, second = 42, values = linkedMapOf("body" to 5.0)),
        row("tsk001", ItemKind.TASK, TaskSubtype.TODO, "交周报", 5_000L),
        row("tsk002", ItemKind.TASK, TaskSubtype.TODO, "买牛奶", 6_000L,
            dueDate = "2026-10-05", parentId = "tsk001", values = linkedMapOf("emo" to 0.5)),
    )

    private val planRows = listOf(
        row("pln000", ItemKind.PLAN, null, "年度目标", 7_000L,
            values = linkedMapOf("act" to 10.0, "lang" to 2.0)),
        // 标题里带 `|`：必须被转义，否则导入时被拆成两列且不报错。
        row("pln001", ItemKind.PLAN, null, "读书 | 摘抄", 8_000L, status = ItemStatus.DONE),
        // 标题里带反斜杠：与 `|` 叠加时转义顺序必须正确，否则 `\n` 被读成换行。
        row("pln002", ItemKind.PLAN, null, "路径 C:\\notes", 9_000L,
            status = ItemStatus.SKIPPED, values = linkedMapOf("lang" to 1.0)),
    )

    private val settings = linkedMapOf(
        "tz" to "Asia/Shanghai",
        "theme" to "dark",
        "first_run" to "2026-10-04",
    )

    private val snapshot = MdSnapshot(
        dimensions = dimensions,
        habits = habitRows.map { it.item },
        tasks = taskRows.map { it.item },
        plans = planRows.map { it.item },
        dimensionValues = (habitRows + taskRows + planRows).associate { it.item.id to it.values },
        schedules = habitRows.mapIndexed { i, r -> r.item.id to habitRules[i] }.toMap(),
        settings = settings,
    )

    @Test
    fun `导出产物恰好是五个文件`() {
        val files = MdExporter.files(snapshot, generated)
        assertEquals(Md.FileName.ALL.toSet(), files.keys.toSet(),
            "少一个文件就意味着它那一整批数据在往返中蒸发")
    }

    @Test
    fun `解析结果与原始数据逐项相等`() {
        val parsed = MdImporter.parse(MdExporter.files(snapshot, generated))

        assertEquals(5, parsed.dimensions.size)
        assertEquals("body", parsed.dimensions[0].key)
        assertEquals("体质", parsed.dimensions[0].name)
        assertEquals(0, parsed.dimensions[0].sortOrder)

        assertEquals(5, parsed.habits.size)
        assertEquals("早睡", parsed.habits[0].title)
        assertEquals(RepeatSpec(days = 1), parsed.habits[0].repeat)
        // 断言按**标题**而不是下标定位：往 habitRules 里加一条规则会让下标整体平移，
        // 而"第 2 条习惯应该是每周一三"这种断言失败时看不出到底哪条规则跑偏了。
        assertEquals(
            habitRules[1],
            parsed.habits.single { it.title == "每周复盘" }.repeat,
            "每周一三必须原样还原（选择器的 csv 曾经翻错方向，导出后导不回来）",
        )
        assertEquals(
            habitRules[2],
            parsed.habits.single { it.title == "喝水" }.repeat,
            "每月 15 号必须还原成『月间隔 1 + 几号 15』",
        )
        assertEquals(
            habitRules[3],
            parsed.habits.single { it.title == "复合重复规则" }.repeat,
            "并集（每周五 且 每月 1 2 7 号）必须原样还原——RRULE 结构上表达不了这一类",
        )
        assertEquals(
            habitRules[4],
            parsed.habits.single { it.title == "年末回顾" }.repeat,
            "选择的月份和日期应一并往返",
        )

        assertEquals(3, parsed.tasks.size)
        assertEquals("2026-10-05", parsed.tasks[0].dueDate)
        assertEquals(900, parsed.tasks[0].dueMinute)
        assertEquals(42, parsed.tasks[0].dueSecond)
        assertNull(parsed.tasks[1].dueDate, "待办没有日期")
        assertNull(parsed.tasks[1].dueMinute, "待办没有时刻")
        assertEquals("交周报", parsed.tasks[2].parentTitle, "父子关系用标题承载")
        assertEquals(linkedMapOf("emo" to 0.5), parsed.tasks[2].values)

        assertEquals(3, parsed.plans.size)
        assertEquals(ItemStatus.SKIPPED, parsed.plans[2].status)
        assertEquals("读书 | 摘抄", parsed.plans[1].title, "转义的竖线必须还原成原字符")
        assertEquals("路径 C:\\notes", parsed.plans[2].title)

        assertEquals(settings, parsed.settings)
        assertEquals(11, parsed.itemCount, "5 习惯 + 3 任务 + 3 计划，少算一条就说明有条目被吞了")
        assertEquals(emptyList<String>(), parsed.problems, "自己导出的文件不该报出问题")
    }

    @Test
    fun `往返后两份文件逐字节相同`() {
        val first = MdExporter.files(snapshot, generated)
        val second = MdExporter.files(rebuild(MdImporter.parse(first)), generated)

        for (name in Md.FileName.ALL) {
            assertEquals(
                first[name], second[name],
                "$name 往返后字节不同：说明导出顺序或数值编码在某处依赖了遍历顺序，" +
                    "第二次导入会与第一次产生不同的行序或字节序。",
            )
        }
        assertEquals(first, second, "整份产物必须逐字节相同")
    }

    @Test
    fun `再往返一次不再漂移`() {
        val once = MdExporter.files(snapshot, generated)
        val twice = MdExporter.files(rebuild(MdImporter.parse(once)), generated)
        val thrice = MdExporter.files(rebuild(MdImporter.parse(twice)), generated)
        assertEquals(twice, thrice, "若第一次往返已稳定，第二次必然相同")
    }

    @Test
    fun `转义字符在文件里可见、在往返后还原`() {
        val plansMd = MdExporter.files(snapshot, generated).getValue(Md.FileName.PLANS)
        assertTrue(plansMd.contains("读书 \\| 摘抄"), "竖线必须转义，否则导入时被拆列：\n$plansMd")
        assertTrue(plansMd.contains("C:\\\\notes"), "反斜杠必须先转义，否则 `\\n` 被读成换行")
    }

    /**
     * 由解析结果重建快照——**完全合成** id 与 createdAt，不借用原始快照。
     *
     * 这是刻意的：md 里没有 id，也没有 createdAt，导入时由 data 层新分配。
     * 借用原值会让"往返一致"退化成同义反复，什么也验证不到。
     * 合成规则必须与导出排序兼容：createdAt 按**解析出的顺序**单调递增，
     * 于是 `sortedBy { createdAt }` 复现文件里的行序。
     */
    private fun rebuild(p: MdImporter.Parsed): MdSnapshot {
        val habits = p.habits.mapIndexed { i, h ->
            Item(
                id = habId(i), kind = ItemKind.TASK, taskSubtype = TaskSubtype.HABIT,
                title = h.title, status = h.status, dueDate = null, dueMinute = h.dueMinute,
                dueSecond = h.dueSecond,
                createdAt = (i + 1) * 1_000L, updatedAt = (i + 1) * 1_000L,
            )
        }
        val tasks = p.tasks.mapIndexed { i, t ->
            val parentIdx = t.parentTitle?.let { pt -> p.tasks.indexOfFirst { it.title == pt } }
            Item(
                id = tskId(i), kind = ItemKind.TASK, taskSubtype = TaskSubtype.TODO,
                title = t.title, status = t.status, dueDate = t.dueDate, dueMinute = t.dueMinute,
                dueSecond = t.dueSecond,
                parentId = if (parentIdx != null && parentIdx >= 0) tskId(parentIdx) else null,
                createdAt = (i + 1) * 1_000L, updatedAt = (i + 1) * 1_000L,
            )
        }
        val plans = p.plans.mapIndexed { i, pl ->
            Item(
                id = plnId(i), kind = ItemKind.PLAN, taskSubtype = null, title = pl.title,
                status = pl.status, createdAt = (i + 1) * 1_000L, updatedAt = (i + 1) * 1_000L,
            )
        }

        // 保留解析出的键序：Md.encodeValues 按 map 顺序输出，重排就会让字节不同
        val valuesByItem = LinkedHashMap<String, Map<String, Double>>()
        p.habits.forEachIndexed { i, h -> valuesByItem[habId(i)] = LinkedHashMap(h.values) }
        p.tasks.forEachIndexed { i, t -> valuesByItem[tskId(i)] = LinkedHashMap(t.values) }
        p.plans.forEachIndexed { i, pl -> valuesByItem[plnId(i)] = LinkedHashMap(pl.values) }

        return MdSnapshot(
            dimensions = p.dimensions.map {
                Dimension(
                    key = it.key, name = it.name, sortOrder = it.sortOrder,
                )
            },
            habits = habits, tasks = tasks, plans = plans,
            dimensionValues = valuesByItem,
            schedules = p.habits.indices.associate { habId(it) to p.habits[it].repeat },
            settings = p.settings,
        )
    }

    private fun habId(i: Int) = "hab%03d".format(i)
    private fun tskId(i: Int) = "tsk%03d".format(i)
    private fun plnId(i: Int) = "pln%03d".format(i)
}