package cumulo.core.md

import cumulo.core.model.Dimension
import cumulo.core.model.ItemStatus
import cumulo.core.scheduling.RepeatSpec

/**
 * Markdown 导入器。**先全量解析，再交给 data 层写库。**
 *
 * ### 为什么解析与写入必须分成两段
 *
 * 导入的是一整批数据。如果边解析边写，用户改坏了一个 md 表格的第三行，
 * 前两行已经进了库——而库没有"撤销导入"可用（事件不可变），
 * 事后无法回答"哪些是这次导入进来的"。
 *
 * 所以这里是**纯函数**：输入文件内容，输出解析结果。
 * 任何一个文件解析失败就抛 [MdFormatException]，**一行都不会写**。
 * data 层拿到完整结果后才开事务。
 */
object MdImporter {

    private val KEY_PATTERN = Regex("^[a-z0-9_]+$")
    private val DATE_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /**
     * 解析产物。
     *
     * [problems] 是"能继续但需要用户知道的异常"（父标题不存在、标题重复…）。
     * 它**不**导致失败——中断一次导入去修一个悬空的父标题，
     * 代价远大于让它变成顶层气泡。
     */
    data class Parsed(
        val dimensions: List<ParsedDimension>,
        val habits: List<ParsedHabit>,
        val tasks: List<ParsedTask>,
        val plans: List<ParsedPlan>,
        val settings: Map<String, String>,
        val problems: List<String> = emptyList(),
    ) {
        val itemCount: Int get() = habits.size + tasks.size + plans.size
    }

    /** v3 只剩三列；旧 v2 的第四列「颜色」读入后忽略。 */
    data class ParsedDimension(
        val key: String,
        val name: String,
        val sortOrder: Int,
    )

    data class ParsedHabit(
        val title: String,
        val repeat: RepeatSpec,
        val dueMinute: Int?,
        val dueSecond: Int?,
        val status: ItemStatus,
        val values: Map<String, Double>,
    )

    data class ParsedTask(
        val title: String,
        val dueDate: String?,
        val dueMinute: Int?,
        val dueSecond: Int?,
        val status: ItemStatus,
        val values: Map<String, Double>,
        val parentTitle: String?,
        /** 旧 v2 文件没有这一列 → null；导入时保留库里的默认顺序。 */
        val sortOrder: Int? = null,
    )

    /**
     * @param tableJson 计划表格的编码（`PlanTable.encode()`）。**缺列为 null**——
     *   上一版导出的文件只有三列，导入时按"没有表格"处理，而不是报错。
     */
    data class ParsedPlan(
        val title: String,
        val status: ItemStatus,
        val values: Map<String, Double>,
        val tableJson: String? = null,
    )

    /**
     * 解析全部文件。
     *
     * 缺文件不算错（用户可能只导出了其中一部分）；但**表头必须对得上**——
     * 列序错了必须在导入前发现，否则"日期"里的值会被当成"状态"读进去，
     * 而且不报错。
     */
    fun parse(files: Map<String, String>): Parsed {
        val problems = ArrayList<String>()

        val dimensions = readTable(files, Md.FileName.DIMENSIONS, dimensionHeader()) { cells, where ->
            parseDimension(cells, where)
        }

        val habits = readTable(files, Md.FileName.HABITS, habitHeader()) { cells, where ->
            if (cells.isEmpty()) throw MdFormatException("$where：列不足")
            val title = cells[0].trim()
            if (title.isBlank()) throw MdFormatException("$where：标题不能为空")
            val hasYearMonths = cells.size >= 10
            val timeColumn = if (hasYearMonths) 7 else 6
            val (dueMinute, dueSecond) = parseTime(cells.getOrElse(timeColumn) { "" }, where)
            ParsedHabit(
                title = title,
                repeat = Md.decodeRepeat(
                    years = cells.getOrElse(1) { "" },
                    months = cells.getOrElse(2) { "" },
                    days = cells.getOrElse(3) { "" },
                    weekdays = cells.getOrElse(4) { "" },
                    monthDays = cells.getOrElse(5) { "" },
                    where = where,
                    yearMonths = if (hasYearMonths) cells.getOrElse(6) { "" } else "",
                ),
                dueMinute = dueMinute,
                dueSecond = dueSecond,
                status = Md.decodeStatus(cells.getOrElse(timeColumn + 1) { "" }, where),
                values = Md.decodeValues(cells.getOrElse(timeColumn + 2) { "" }, where),
            )
        }

        val tasks = readTable(
            files, Md.FileName.TASKS, taskHeader(), allowShorterHeader = true,
        ) { cells, where ->
            if (cells.isEmpty()) throw MdFormatException("$where：列不足")
            val title = cells[0].trim()
            if (title.isBlank()) throw MdFormatException("$where：标题不能为空")
            val date = cells.getOrElse(1) { "" }.trim().ifBlank { null }
            if (date != null) requireIsoDate(date, where)
            val (dueMinute, dueSecond) = parseTime(cells.getOrElse(2) { "" }, where)
            val orderCell = cells.getOrElse(6) { "" }.trim()
            val order = if (orderCell.isEmpty()) null else orderCell.toIntOrNull()
                ?: throw MdFormatException("$where：顺序 '$orderCell' 不是整数")
            ParsedTask(
                title = title,
                dueDate = date,
                dueMinute = dueMinute,
                dueSecond = dueSecond,
                status = Md.decodeStatus(cells.getOrElse(3) { "" }, where),
                values = Md.decodeValues(cells.getOrElse(4) { "" }, where),
                parentTitle = cells.getOrElse(5) { "" }.trim().ifBlank { null },
                sortOrder = order,
            )
        }

        val plans = readTable(
            files, Md.FileName.PLANS, planHeader(), allowShorterHeader = true,
        ) { cells, where ->
            if (cells.isEmpty()) throw MdFormatException("$where：列不足")
            val title = cells[0].trim()
            if (title.isBlank()) throw MdFormatException("$where：标题不能为空")
            ParsedPlan(
                title = title,
                status = Md.decodeStatus(cells.getOrElse(1) { "" }, where),
                values = Md.decodeValues(cells.getOrElse(2) { "" }, where),
                tableJson = cells.getOrElse(3) { "" }.trim().ifBlank { null },
            )
        }

        val settings = files[Md.FileName.SETTINGS]?.let { parseSettings(it) } ?: emptyMap()

        // ── 交叉校验：只报问题，不中断 ──
        val taskTitles = tasks.groupingBy { it.title }.eachCount()
        for (t in tasks) {
            val parent = t.parentTitle
            if (parent != null && parent !in taskTitles) {
                problems += "${Md.FileName.TASKS}：「${t.title}」的父标题「$parent」不在文件里，" +
                    "已按独立任务处理"
            } else if (parent != null && (taskTitles[parent] ?: 0) > 1) {
                problems += "${Md.FileName.TASKS}：「${t.title}」的父标题「$parent」不唯一，将使用首个可用父任务"
            }
        }
        for ((title, count) in taskTitles) {
            if (count > 1) {
                problems += "${Md.FileName.TASKS}：标题「$title」出现 $count 次，" +
                    "将按出现顺序分别匹配已有条目"
            }
        }
        val dupKeys = dimensions.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        for (key in dupKeys) {
            problems += "${Md.FileName.DIMENSIONS}：key '$key' 在文件里出现多次，只采用第一条"
        }

        return Parsed(dimensions, habits, tasks, plans, settings, problems)
    }

    /**
     * 校验并补全维度：把 [ParsedDimension] 变成可直接落库的 [Dimension]。
     *
     * ### 身份判定与冲突规则（导入的唯一事实源）
     *
     * md 里没有 id，只有 key 与标题，所以**自然键**就是身份：
     *
     * - 维度：`key`；
     * - 任务 / 习惯 / 计划：**同表内的标题**（任务按 `todo`、习惯按 `habit`、
     *   计划按 `plan`，跨表同名互不相干——"喝水"作为习惯和作为待办是两条记录）。
     *
     * 同键 / 同名 → **覆盖更新**，不新增重复行：用户改完 md 再导回来，
     * 期望的是**文件里的内容生效**。跳过会让"我明明改了却没反应"。
     *
     * 维度的覆盖有一个额外代价要说清楚：key 是历史数据的关联键，
     * 覆盖只改**名称 / 顺序**两个展示值，不改 key——
     * 既让文件生效，又不切断 `item_dimensions` 的关联。
     *
     * @param existing 库里已有的 key。
     * @return 全部可落库的维度（含要覆盖的），与给人看的说明。
     */
    fun toDimensions(
        parsed: List<ParsedDimension>,
        existing: Set<String>,
    ): Pair<List<Dimension>, List<String>> {
        val notes = ArrayList<String>()
        val out = ArrayList<Dimension>()
        val seen = HashSet<String>()
        for (d in parsed) {
            // 文件里重名的 key：只采用第一条（重复本身已在 parsed.problems 里报过）
            if (!seen.add(d.key)) continue
            if (d.key in existing) {
                notes += "${Md.FileName.DIMENSIONS}：维度 '${d.key}'（${d.name}）已存在，" +
                    "将按文件覆盖名称与顺序"
            }
            out += Dimension(
                key = d.key,
                name = d.name,
                sortOrder = d.sortOrder,
            )
        }
        return out to notes
    }

    /**
     * 导入计划：把一份解析结果按自然键摊成逐表的「新建 / 更新」。
     *
     * 同名条目依次匹配不同的已有行，多出的文件行新增。
     */
    data class ImportPlan(
        val newDimensions: List<ParsedDimension>,
        val updatedDimensions: List<ParsedDimension>,
        val newTasks: List<ParsedTask>,
        val updatedTasks: List<ParsedTask>,
        val newHabits: List<ParsedHabit>,
        val updatedHabits: List<ParsedHabit>,
        val newPlans: List<ParsedPlan>,
        val updatedPlans: List<ParsedPlan>,
    ) {
        val newItems: Int
            get() = newTasks.size + newHabits.size + newPlans.size
        val updatedItems: Int
            get() = updatedTasks.size + updatedHabits.size + updatedPlans.size
        /** 会落到库里的行数（不含维度）。重复导入同一份文件时它恒为文件里的行数。 */
        val itemCount: Int get() = newItems + updatedItems
    }

    fun planImport(
        parsed: Parsed,
        existingDimensionKeys: Set<String>,
        existingTaskTitles: Collection<String>,
        existingHabitTitles: Collection<String>,
        existingPlanTitles: Collection<String>,
    ): ImportPlan {
        val newDims = ArrayList<ParsedDimension>()
        val updatedDims = ArrayList<ParsedDimension>()
        val seenDimKeys = HashSet<String>()
        for (d in parsed.dimensions) {
            if (!seenDimKeys.add(d.key)) continue
            if (d.key in existingDimensionKeys) updatedDims += d else newDims += d
        }

        val newTasks = ArrayList<ParsedTask>()
        val updatedTasks = ArrayList<ParsedTask>()
        val taskMatches = matchTitles(parsed.tasks.map { it.title }, existingTaskTitles.mapIndexed { i, title -> title to i })
        for ((index, t) in parsed.tasks.withIndex()) {
            if (taskMatches[index] == null) newTasks += t else updatedTasks += t
        }

        val newHabits = ArrayList<ParsedHabit>()
        val updatedHabits = ArrayList<ParsedHabit>()
        val habitMatches = matchTitles(parsed.habits.map { it.title }, existingHabitTitles.mapIndexed { i, title -> title to i })
        for ((index, h) in parsed.habits.withIndex()) {
            if (habitMatches[index] == null) newHabits += h else updatedHabits += h
        }

        val newPlans = ArrayList<ParsedPlan>()
        val updatedPlans = ArrayList<ParsedPlan>()
        val planMatches = matchTitles(parsed.plans.map { it.title }, existingPlanTitles.mapIndexed { i, title -> title to i })
        for ((index, p) in parsed.plans.withIndex()) {
            if (planMatches[index] == null) newPlans += p else updatedPlans += p
        }

        return ImportPlan(
            newDimensions = newDims, updatedDimensions = updatedDims,
            newTasks = newTasks, updatedTasks = updatedTasks,
            newHabits = newHabits, updatedHabits = updatedHabits,
            newPlans = newPlans, updatedPlans = updatedPlans,
        )
    }

    /** Each existing row can satisfy at most one incoming row. */
    fun <T : Any> matchTitles(titles: List<String>, existing: List<Pair<String, T>>): List<T?> {
        val available = existing.groupBy({ it.first }, { it.second })
        val offsets = HashMap<String, Int>()
        return titles.map { title ->
            val offset = offsets[title] ?: 0
            offsets[title] = offset + 1
            available[title]?.getOrNull(offset)
        }
    }

    /** Resolve title-only parents in file order, avoiding self references and cycles. */
    fun taskParents(tasks: List<ParsedTask>, ids: List<String>): List<String?> {
        require(tasks.size == ids.size)
        val candidates = tasks.indices.groupBy { tasks[it].title }
        val parents = arrayOfNulls<String>(tasks.size)
        val indexById = ids.withIndex().associate { it.value to it.index }
        for ((index, task) in tasks.withIndex()) {
            val possible = task.parentTitle?.let { candidates[it] }.orEmpty()
            for (parentIndex in possible) {
                if (parentIndex == index) continue
                var ancestor: Int? = parentIndex
                var cyclic = false
                while (ancestor != null) {
                    if (ancestor == index) { cyclic = true; break }
                    ancestor = parents[ancestor]?.let { indexById[it] }
                }
                if (!cyclic) { parents[index] = ids[parentIndex]; break }
            }
        }
        return parents.toList()
    }

    /**
     * 校验 `YYYY-MM-DD`。
     *
     * ### 为什么**不能**只正则
     *
     * 正则只管形状：`2026-13-40` 形状完全合法，但它不是一个真实存在的日子。
     * 而本文件是要被**人手改**的——`2026-02-30`（平年二月三十日）这类错误
     * 只会来自手改。它一旦被放行，会一路写进 `items.due_date`，
     * 之后再没有任何地方会拒绝它：时间线按字符串排序，
     * 那天只会变成一条**永远匹配不到任何 occurrence** 的孤儿记录。
     *
     * 所以这里用 `LocalDate.parse` 做真实日历校验。
     */
    private fun requireIsoDate(date: String, where: String) {
        if (!DATE_PATTERN.matches(date)) {
            throw MdFormatException("$where：日期 '$date' 非法（应为 YYYY-MM-DD）")
        }
        try {
            java.time.LocalDate.parse(date)
        } catch (e: java.time.DateTimeException) {
            throw MdFormatException("$where：日期 '$date' 不是真实存在的日子")
        }
    }

    /** `HH:mm[:ss]` → 一天内的分钟与秒。空 = 无时刻（待办）。 */
    fun parseTime(cell: String, where: String): Pair<Int?, Int?> {
        val text = cell.trim()
        if (text.isEmpty()) return null to null
        val parts = text.split(':')
        if (parts.size !in 2..3) throw MdFormatException("$where：时间 '$text' 应为 HH:mm 或 HH:mm:ss")
        val h = parts[0].toIntOrNull()
            ?: throw MdFormatException("$where：时间 '$text' 的小时不是数字")
        val m = parts[1].toIntOrNull()
            ?: throw MdFormatException("$where：时间 '$text' 的分钟不是数字")
        val s = if (parts.size == 3) {
            parts[2].toIntOrNull()
                ?: throw MdFormatException("$where：时间 '$text' 的秒不是数字")
        } else {
            0
        }
        if (h !in 0..23 || m !in 0..59 || s !in 0..59) {
            throw MdFormatException("$where：时间 '$text' 越界")
        }
        return (h * 60 + m) to s
    }

    // ── 内部 ──────────────────────────────────────────────────────────

    /**
     * 习惯表头。**十列**。
     *
     * 上一版是五列（`标题 | 重复规则 | 时间 | 状态 | 维度数值`）。
     * 旧文件会被 [requireHeader] 明确拒绝，并提示重新导出——
     * 而不是"尽力猜"：猜意味着 `每天` 要还原成 `0 0 1`，
     * 那种映射表一旦查错方向就会「导出成功、导回失败」，
     * 而这次删除正是为了根除它。宁可让用户重导一次。
     */
    private fun habitHeader() = listOf(
        Md.HabitColumns.TITLE, Md.HabitColumns.REPEAT_YEARS, Md.HabitColumns.REPEAT_MONTHS,
        Md.HabitColumns.REPEAT_DAYS, Md.HabitColumns.REPEAT_WEEKDAYS,
        Md.HabitColumns.REPEAT_MONTHDAYS, Md.HabitColumns.REPEAT_YEARMONTHS,
        Md.HabitColumns.TIME,
        Md.HabitColumns.STATUS, Md.HabitColumns.VALUES,
    )

    private fun previousHabitHeader() = listOf(
        Md.HabitColumns.TITLE, Md.HabitColumns.REPEAT_YEARS, Md.HabitColumns.REPEAT_MONTHS,
        Md.HabitColumns.REPEAT_DAYS, Md.HabitColumns.REPEAT_WEEKDAYS,
        Md.HabitColumns.REPEAT_MONTHDAYS, Md.HabitColumns.TIME,
        Md.HabitColumns.STATUS, Md.HabitColumns.VALUES,
    )

    private fun dimensionHeader() = listOf(
        Md.DimensionColumns.KEY, Md.DimensionColumns.NAME, Md.DimensionColumns.ORDER,
    )

    private fun legacyDimensionHeader() = listOf(
        Md.DimensionColumns.KEY, Md.DimensionColumns.NAME,
        Md.DimensionColumns.LEGACY_COLOR, Md.DimensionColumns.ORDER,
    )

    private fun taskHeader() = listOf(
        Md.TaskColumns.TITLE, Md.TaskColumns.DATE, Md.TaskColumns.TIME,
        Md.TaskColumns.STATUS, Md.TaskColumns.VALUES, Md.TaskColumns.PARENT,
        Md.TaskColumns.ORDER,
    )

    private fun planHeader() = listOf(
        Md.PlanColumns.TITLE, Md.PlanColumns.STATUS, Md.PlanColumns.VALUES,
        Md.PlanColumns.TABLE,
    )

    private fun parseDimension(cells: List<String>, where: String): ParsedDimension {
        if (cells.size < 3) {
            throw MdFormatException("$where：至少需要 3 列（key/名称/顺序），实际 ${cells.size} 列")
        }
        val key = cells[0].trim()
        if (key.isBlank()) throw MdFormatException("$where：key 不能为空")
        if (!KEY_PATTERN.matches(key)) {
            throw MdFormatException("$where：key '$key' 非法（只允许小写字母、数字、下划线）")
        }
        val order = cells[2].trim()
        val sortOrder = if (order.isEmpty()) 0 else order.toIntOrNull()
            ?: throw MdFormatException("$where：顺序 '$order' 不是整数")
        return ParsedDimension(
            key = key,
            name = cells[1].trim().ifBlank { key },
            sortOrder = sortOrder,
        )
    }

    /** 旧习惯表头（含单列「重复规则」）。**只用于报错**，不参与解析。 */
    private val LEGACY_HABIT_HEADER = listOf("标题", "重复规则", "时间", "状态", "维度数值")

    /**
     * 读一个 md 表格文件并逐行回调。
     *
     * 跳过 front-matter、`#` 标题行、空行与分隔行（`|---|`）。
     */
    /**
     * @param allowShorterHeader 允许"表头是期望表头的前缀"（少最后几列）。
     *   只有 `plans.md` 用它：加「表格」列时上一版的文件还是三列，
     *   而拒绝它们等于逼用户重导一次——他手上的数据本来就没有表格。
     */
    private fun <T> readTable(
        files: Map<String, String>,
        fileName: String,
        expectedHeader: List<String>,
        allowShorterHeader: Boolean = false,
        row: (cells: List<String>, where: String) -> T,
    ): List<T> {
        val text = files[fileName] ?: return emptyList()
        val out = ArrayList<T>()
        var headerChecked = false
        var legacyDimensionColor = false
        text.lineSequence().forEachIndexed { index, raw ->
            val lineNo = index + 1
            val line = raw.trim()
            if (line.isEmpty() || line == "---" || line.startsWith("#")) return@forEachIndexed
            if (!line.startsWith("|")) return@forEachIndexed
            val cells = splitRow(line)
            if (isSeparator(cells)) return@forEachIndexed
            if (!headerChecked) {
                val actual = cells.map { it.trim() }
                if (fileName == Md.FileName.DIMENSIONS && actual == legacyDimensionHeader()) {
                    legacyDimensionColor = true
                } else {
                    requireHeader(actual, expectedHeader, fileName, lineNo, allowShorterHeader)
                }
                headerChecked = true
                return@forEachIndexed
            }
            if (cells.all { it.isBlank() }) return@forEachIndexed
            val normalized = if (legacyDimensionColor) {
                cells.filterIndexed { i, _ -> i != 2 }
            } else {
                cells
            }
            out += row(normalized, "$fileName 第 $lineNo 行")
        }
        if (!headerChecked && text.lineSequence().any { it.trim().startsWith("|") }) {
            throw MdFormatException(
                "$fileName：表头不匹配，期望 ${expectedHeader.joinToString(" / ")}"
            )
        }
        return out
    }

    private fun requireHeader(
        actual: List<String>,
        expected: List<String>,
        fileName: String,
        lineNo: Int,
        allowShorterHeader: Boolean = false,
    ) {
        if (expected == habitHeader() && actual == previousHabitHeader()) return
        if (allowShorterHeader && actual.size < expected.size && actual == expected.take(actual.size)) {
            return
        }
        if (actual.size < expected.size) {
            // 上一版的 habits.md 是五列（单列「重复规则」）。这类文件**明确报错**，
            // 不做兼容映射：把「每天」还原成 `0 0 1` 需要一张中文↔规则映射表，
            // 而映射表正是"导出成功、导回失败"的来源（见 MdExporter 的注释）。
            if (expected == habitHeader() &&
                actual.take(LEGACY_HABIT_HEADER.size).map { it.trim() } == LEGACY_HABIT_HEADER
            ) {
                throw MdFormatException(
                    "$fileName 第 $lineNo 行：这是上一版导出的文件（重复规则是单列「每天 / 每周」）。" +
                        "重复规则已改成三列数字（重复年 / 重复月 / 重复天）。" +
                        "请在「设置 → 数据」里重新导出一份再导入。"
                )
            }
            // 先逐列比对再报“少列”：列序错乱时用户需要知道错的是哪一列，
            // 只说“只有 6 列”会把真正的错误藏起来。
            for (i in actual.indices) {
                if (actual[i].trim() != expected[i]) {
                    throw MdFormatException(
                        "$fileName 第 $lineNo 行：第 ${i + 1} 列应是「${expected[i]}」，实际「${actual[i].trim()}」"
                    )
                }
            }
            throw MdFormatException(
                "$fileName 第 $lineNo 行：表头只有 ${actual.size} 列，" +
                    "期望至少 ${expected.size} 列（${expected.joinToString(" / ")}）"
            )
        }
        for (i in expected.indices) {
            if (actual[i].trim() != expected[i]) {
                throw MdFormatException(
                    "$fileName 第 $lineNo 行：第 ${i + 1} 列应是「${expected[i]}」，实际「${actual[i].trim()}」"
                )
            }
        }
    }

    internal fun isSeparator(cells: List<String>): Boolean =
        cells.isNotEmpty() && cells.all { it.isNotEmpty() && it.all { ch -> ch == '-' || ch == ':' } }

    /** 处理转义 `\|` 的拆行。用 `split('|')` 会把转义列拆坏。 */
    internal fun splitRow(line: String): List<String> {
        val cells = ArrayList<String>()
        val sb = StringBuilder()
        var i = 0
        val body = line.trim().removePrefix("|").removeSuffix("|")
        while (i < body.length) {
            val c = body[i]
            when {
                c == '\\' && i + 1 < body.length -> { sb.append(body[i + 1]); i += 2 }
                c == '|' -> { cells.add(sb.toString().trim()); sb.clear(); i++ }
                else -> { sb.append(c); i++ }
            }
        }
        cells.add(sb.toString().trim())
        return cells
    }

    private fun parseSettings(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var headerChecked = false
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line == "---" || line.startsWith("#")) return@forEach
            if (!line.startsWith("|")) return@forEach
            val cells = splitRow(line)
            if (isSeparator(cells)) return@forEach
            if (!headerChecked) {
                headerChecked = true
                return@forEach
            }
            if (cells.size < 2) return@forEach
            val key = cells[0].trim()
            if (key.isNotBlank()) out[key] = cells[1].trim()
        }
        return out
    }
}
