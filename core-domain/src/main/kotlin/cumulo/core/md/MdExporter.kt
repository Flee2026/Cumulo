package cumulo.core.md

import cumulo.core.md.Md.Section
import cumulo.core.scheduling.RepeatSpec
import cumulo.core.time.LocalDateResolver

/**
 * [MdSnapshot] → Markdown 文本。**输出必须可被 [MdImporter] 逐字节读回**。
 *
 * v3 是**一份文档**：顶部一个 front-matter、一个 `exported` 时间戳，
 * 下面是 `## 维度 / 习惯 / 待办 / 计划 / 设置`。旧 v2 的 `## dimensions.md`
 * 分节仍可导入，但不再导出。
 */
object MdExporter {

    /**
     * 转义表格单元格里的 `|` 与 `\`。
     *
     * 用户会写「读书 | 摘抄」这种标题。不转义的话它在文件里看着完全正常，
     * 但导入时会被拆成两列。反斜杠也要先转义，否则 `C:\notes` 会让
     * 紧跟其后的 `n` 被当成转义序列。
     */
    private fun cell(text: String): String =
        text.replace("\\", "\\\\").replace("|", "\\|")

    fun dimensions(s: MdSnapshot): String = buildString {
        appendLine(Md.DimensionColumns.HEADER)
        appendLine("|---|---|---|")
        for (d in s.dimensions.sortedBy { it.sortOrder }) {
            appendLine("| ${cell(d.key)} | ${cell(d.name)} | ${d.sortOrder} |")
        }
    }

    fun habits(s: MdSnapshot): String = buildString {
        appendLine(Md.HabitColumns.HEADER)
        appendLine("|---|---|---|---|---|---|---|---|---|---|")
        for (h in s.habits.sortedBy { it.createdAt }) {
            val r = s.schedules[h.id] ?: RepeatSpec.NONE
            append("| ${cell(h.title)} | ${r.years} | ${r.months} | ${r.days} |")
            append(" ${RepeatSpec.weekdaysCsv(r.weekdays)} | ${RepeatSpec.monthDaysCsv(r.monthDays)} |")
            append(" ${RepeatSpec.yearMonthsCsv(r.yearMonths)} |")
            append(" ${timeLabel(h.dueMinute, h.dueSecond)} | ${Md.encodeStatus(h.status)} |")
            append(" ${Md.encodeValues(s.dimensionValues[h.id].orEmpty())} |")
            appendLine()
        }
    }

    fun tasks(s: MdSnapshot): String = buildString {
        appendLine(Md.TaskColumns.HEADER)
        appendLine("|---|---|---|---|---|---|---|")
        // 父子关系在 md 里用**标题**承载，不写 id：id 是本库私有的。
        val byId = s.allItems().associate { it.id to it.title }
        for (t in s.tasks.sortedWith(compareBy({ it.sortOrder }, { it.createdAt }))) {
            val parentTitle = t.parentId?.let { byId[it] }.orEmpty()
            append("| ${cell(t.title)} | ${cell(t.dueDate.orEmpty())} |")
            append(" ${timeLabel(t.dueMinute, t.dueSecond)} |")
            append(" ${Md.encodeStatus(t.status)} |")
            append(" ${Md.encodeValues(s.dimensionValues[t.id].orEmpty())} | ${cell(parentTitle)} |")
            append(" ${t.sortOrder} |")
            appendLine()
        }
    }

    /** 全部条目。子任务的父级可能不是任务，所以范围要全。 */
    private fun MdSnapshot.allItems(): List<cumulo.core.model.Item> = habits + tasks + plans

    fun plans(s: MdSnapshot): String = buildString {
        appendLine(Md.PlanColumns.HEADER)
        appendLine("|---|---|---|---|")
        for (p in s.plans.sortedBy { it.createdAt }) {
            append("| ${cell(p.title)} | ${Md.encodeStatus(p.status)} |")
            append(" ${Md.encodeValues(s.dimensionValues[p.id].orEmpty())} |")
            // 表格编码本身也走 `cell()`：列分隔与行分隔里的 `|` 必须再转义一层。
            append(" ${cell(p.note.orEmpty())} |")
            appendLine()
        }
    }

    fun settings(s: MdSnapshot): String = buildString {
        appendLine("| 键 | 值 |")
        appendLine("|---|---|")
        for ((k, v) in s.settings) {
            appendLine("| ${cell(k)} | ${cell(v)} |")
        }
    }

    /**
     * 时刻格。`null` → 空串。不能写 `00:00`：空表示“没有指定时刻”，
     * 而 `00:00` 是一个真实时刻。
     */
    private fun timeLabel(minute: Int?, second: Int?): String =
        minute?.let { LocalDateResolver.timeLabel(it, second ?: 0) } ?: ""

    /** 内部按旧文件名映射的分节体（不含 front-matter）。供测试与旧调用方使用。 */
    fun files(s: MdSnapshot, @Suppress("UNUSED_PARAMETER") generatedLocal: String = ""): Map<String, String> = linkedMapOf(
        Md.FileName.DIMENSIONS to dimensions(s),
        Md.FileName.HABITS to habits(s),
        Md.FileName.TASKS to tasks(s),
        Md.FileName.PLANS to plans(s),
        Md.FileName.SETTINGS to settings(s),
    )

    /** v3 单文档：一个 front-matter、一个时间戳、中文分节。 */
    fun document(s: MdSnapshot, exportedLocal: String): String = buildString {
        append(Md.frontMatter(exportedLocal))
        val bodies = files(s)
        for (section in Section.entries) {
            appendLine("## ${section.title}")
            appendLine()
            append(bodies.getValue(section.fileName))
            appendLine()
        }
    }
}
