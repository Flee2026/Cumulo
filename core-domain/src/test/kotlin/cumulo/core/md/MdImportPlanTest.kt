package cumulo.core.md

import cumulo.core.model.Dimension
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.RepeatSpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.DayOfWeek

/**
 * 导入的身份判定与覆盖规则。
 *
 * ### 这条测试守的是什么
 *
 * 需求原文：「导入同主键/名称覆盖而不增重复项」。
 * 真机实测过的 bug 与它正好相反：每一条都用新 UUID 新建，
 * 于是"导一次、导一次"就多一份——习惯页多出四条同名习惯，
 * 待办页多出几条同名任务，而**每一行单独看都合理，只有总数不对**。
 *
 * 所以这里钉住两件事：
 * 1. **自然键**是什么：维度按 key，条目按同表内的标题
 *    （任务 todo / 习惯 habit / 计划 plan 三张表互不相干）；
 * 2. **同一份文件导两次，库里还是那几条**——第二次全部命中 UPDATE，
 *    一条 INSERT 都没有。
 *
 * `planImport` 是写入逻辑的纯函数镜像，data 层的 upsert 必须与它同规则。
 */
class MdImportPlanTest {

    private val generated = "2026-10-04T21:30:00+08:00"

    /** 一个小而全的快照：3 维度、1 习惯、1 待办、1 计划。 */
    private fun snapshot(): MdSnapshot {
        val habit = Item(
            id = "hab000", kind = ItemKind.TASK, taskSubtype = TaskSubtype.HABIT,
            title = "早睡", status = ItemStatus.PENDING, dueMinute = 1380, dueSecond = 0,
            createdAt = 1_000L, updatedAt = 1_000L,
        )
        val task = Item(
            id = "tsk000", kind = ItemKind.TASK, taskSubtype = TaskSubtype.TODO,
            title = "交周报", status = ItemStatus.PENDING, dueDate = "2026-10-05",
            dueMinute = 540, dueSecond = 30, createdAt = 2_000L, updatedAt = 2_000L,
        )
        val plan = Item(
            id = "pln000", kind = ItemKind.PLAN, taskSubtype = null,
            title = "年度目标", status = ItemStatus.PENDING,
            createdAt = 3_000L, updatedAt = 3_000L,
        )
        return MdSnapshot(
            dimensions = listOf(
                Dimension("body", "体质", 0),
                Dimension("mind", "心智", 1),
                Dimension("soc", "社交", 2),
            ),
            habits = listOf(habit),
            tasks = listOf(task),
            plans = listOf(plan),
            dimensionValues = mapOf(
                habit.id to mapOf("body" to 3.0),
                plan.id to mapOf("mind" to 2.0),
            ),
            schedules = mapOf(habit.id to RepeatSpec(days = 1)),
            settings = emptyMap(),
        )
    }

    /**
     * 把上一次导入的结果摊成"库里已有的"四个集合，模拟第二次导入。
     *
     * 这正是真实流程：第一次导入写完库，库里就有这些 key 与标题了。
     */
    private fun existingOf(
        dimKeys: Set<String>,
        plan: MdImporter.ImportPlan,
    ): List<Set<String>> = listOf(
        dimKeys + (plan.newDimensions + plan.updatedDimensions).map { it.key },
        (plan.newTasks + plan.updatedTasks).map { it.title }.toSet(),
        (plan.newHabits + plan.updatedHabits).map { it.title }.toSet(),
        (plan.newPlans + plan.updatedPlans).map { it.title }.toSet(),
    )

    private fun planOf(parsed: MdImporter.Parsed, existing: List<Set<String>>) =
        MdImporter.planImport(
            parsed = parsed,
            existingDimensionKeys = existing[0],
            existingTaskTitles = existing[1],
            existingHabitTitles = existing[2],
            existingPlanTitles = existing[3],
        )

    private fun emptyPlan(parsed: MdImporter.Parsed) =
        planOf(parsed, listOf(emptySet(), emptySet(), emptySet(), emptySet()))

    @Test
    fun `第一次导入全是新建`() {
        val parsed = MdImporter.parse(MdExporter.files(snapshot(), generated))
        val plan = emptyPlan(parsed)
        assertEquals(3, plan.newDimensions.size)
        assertEquals(0, plan.updatedDimensions.size)
        assertEquals(3, plan.newHabits.size + plan.newTasks.size + plan.newPlans.size)
        assertEquals(0, plan.updatedItems)
        assertEquals(3, plan.itemCount, "1 习惯 + 1 任务 + 1 计划")
    }

    /**
     * 核心性质：**同一份文件导两次，第二次一条新建都没有**。
     *
     * 这条性质断言的正是那个真机 bug 的反面：库里不会多出任何一行。
     */
    @Test
    fun `同一份文件导两次，第二次全是覆盖更新`() {
        val files = MdExporter.files(snapshot(), generated)
        val parsed = MdImporter.parse(files)
        val first = emptyPlan(parsed)

        // 第二次导入时，"库里已有的" = 第一次导入的结果
        val second = planOf(parsed, existingOf(emptySet(), first))

        assertEquals(0, second.newItems, "第二次导入一条新建都没有——否则就是重复条目")
        assertEquals(0, second.newDimensions.size)
        assertEquals(3, second.updatedDimensions.size, "同 key 维度按文件覆盖名称与颜色")
        assertEquals(3, second.updatedItems, "同名条目按文件覆盖，行数不变")
        assertEquals(first.itemCount, second.itemCount, "两次导入的行数必须相同")
    }

    @Test
    fun `同 key 维度返回覆盖说明，key 与关联不被动`() {
        val parsed = MdImporter.parse(
            mapOf(
                Md.FileName.DIMENSIONS to """
                    | key | 名称 | 顺序 |
                    |---|---|---|
                    | body | 体质 | 0 |
                    | newone | 新维度 | 5 |
                """.trimIndent(),
            ),
        )
        val (dims, notes) = MdImporter.toDimensions(parsed.dimensions, setOf("body"))
        assertEquals(2, dims.size, "已存在的 key 也要返回——导入要覆盖它")
        val byKey = dims.associateBy { it.key }
        assertEquals("体质", byKey.getValue("body").name, "key 不动，名称按文件覆盖")
        assertEquals(1, notes.size)
        assertTrue(notes.single().contains("body"), "报告要说清哪个维度被覆盖：${notes.single()}")
    }

    @Test
    fun `文件里重名的条目分别新建并在重复导入时逐行更新`() {
        val parsed = MdImporter.parse(
            mapOf(
                Md.FileName.TASKS to """
                    | 标题 | 日期 | 时间 | 状态 | 维度数值 | 父标题 |
                    |---|---|---|---|---|---|
                    | 喝水 | | | | | |
                    | 喝水 | | | | | |
                """.trimIndent(),
            ),
        )
        val plan = emptyPlan(parsed)
        assertEquals(2, plan.newTasks.size)
        assertEquals(0, plan.updatedTasks.size)
        val second = MdImporter.planImport(parsed, emptySet(), listOf("喝水", "喝水"), emptyList(), emptyList())
        assertEquals(0, second.newTasks.size)
        assertEquals(2, second.updatedTasks.size)
        val partial = MdImporter.planImport(parsed, emptySet(), listOf("喝水"), emptyList(), emptyList())
        assertEquals(1, partial.newTasks.size)
        assertEquals(1, partial.updatedTasks.size)
    }

    @Test
    fun `同名匹配使用不同已有行并保持种类隔离`() {
        val titles = listOf("A", "B", "A", "A")
        val first = MdImporter.matchTitles(titles, listOf("A" to "old-a", "B" to "old-b"))
        assertEquals(listOf("old-a", "old-b", null, null), first)
        val second = MdImporter.matchTitles(
            titles, listOf("A" to "old-a", "B" to "old-b", "A" to "new-a1", "A" to "new-a2"),
        )
        assertEquals(listOf("old-a", "old-b", "new-a1", "new-a2"), second)
        val third = MdImporter.matchTitles(titles, listOf("A" to "old-a", "B" to "old-b", "A" to "new-a1", "A" to "new-a2"))
        assertEquals(second, third)
    }

    @Test
    fun `父标题重名显示警告并为每个子任务使用独立身份`() {
        val parsed = JsonTransfer.parse(
            """{"version":3,"tasks":[{"title":"Parent","status":"pending"},{"title":"Parent","status":"pending"},{"title":"Child","parent":"Parent","status":"pending"},{"title":"Child","parent":"Parent","status":"pending"}]}""",
        )
        assertTrue(parsed.problems.any { it.contains("不唯一") })
        assertTrue(parsed.problems.none { it.contains("同类同名条目将覆盖") })
        assertEquals(
            listOf(null, null, "parent-1", "parent-1"),
            MdImporter.taskParents(parsed.tasks, listOf("parent-1", "parent-2", "child-1", "child-2")),
        )
        val cycle = parsed.tasks.take(2).mapIndexed { index, task ->
            task.copy(title = "T$index", parentTitle = "T${1 - index}")
        }
        assertEquals(listOf("two", null), MdImporter.taskParents(cycle, listOf("one", "two")))
    }

    @Test
    fun `跨表同名互不相干`() {
        // 习惯"喝水"与待办"喝水"是两条记录：它们分属 task_subtype 不同的两张表。
        // 库里已有习惯"喝水"时，文件里的待办"喝水"仍然新建。
        val parsed = MdImporter.parse(
            mapOf(
                Md.FileName.HABITS to """
                    | 标题 | 重复年 | 重复月 | 重复天 | 重复星期 | 重复几号 | 重复月份 | 时间 | 状态 | 维度数值 |
                    |---|---|---|---|---|---|---|---|---|---|
                    | 喝水 | 0 | 0 | 1 | | | | | | |
                """.trimIndent(),
                Md.FileName.TASKS to """
                    | 标题 | 日期 | 时间 | 状态 | 维度数值 | 父标题 |
                    |---|---|---|---|---|---|
                    | 喝水 | | | | | |
                """.trimIndent(),
            ),
        )
        val plan = MdImporter.planImport(
            parsed = parsed,
            existingDimensionKeys = emptySet(),
            existingTaskTitles = emptySet(),
            existingHabitTitles = setOf("喝水"),
            existingPlanTitles = emptySet(),
        )
        assertEquals(0, plan.newHabits.size, "库里的习惯'喝水'按文件覆盖")
        assertEquals(1, plan.updatedHabits.size)
        assertEquals(1, plan.newTasks.size, "待办'喝水'是另一张表的另一条记录")
        assertEquals(0, plan.updatedTasks.size)
    }

    @Test
    fun `改了内容的同名条目走更新而不是新增`() {
        // 用户改了 md 里的时刻再导回来：同名条目必须按新内容覆盖，
        // 否则"我明明改了却没反应"。
        val files = MdExporter.files(snapshot(), generated)
        val parsed = MdImporter.parse(files)
        val first = emptyPlan(parsed)

        // 模拟"改完再导"：标题不变，时刻从 09:00 改成 10:30
        val edited = parsed.copy(
            tasks = parsed.tasks.map { if (it.title == "交周报") it.copy(dueMinute = 630) else it },
        )
        val second = planOf(edited, existingOf(emptySet(), first))
        assertEquals(0, second.newTasks.size, "同名 → 更新，库里不会多出一行")
        assertEquals(1, second.updatedTasks.size)
        assertEquals(630, second.updatedTasks.single().dueMinute, "更新的是新内容")
    }
}
