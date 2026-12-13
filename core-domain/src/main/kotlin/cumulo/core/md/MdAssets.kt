package cumulo.core.md

/**
 * 出厂默认资产的解析器。**与导出格式共用同一套表格语法**——
 * 出厂文件就是导出文件，多一套解析器就多一处会各自漂移的实现。
 *
 * 唯一的差别：`holidays/<year>.md` 每年一个文件，且 front-matter 带 `year`。
 */
object MdAssets {

    /** 一条法定安排或纪念日。 */
    data class HolidayRow(val localDate: String, val name: String, val kind: String)

    private val HOLIDAY_HEADER = listOf("日期", "名称", "类型")

    /**
     * 合法类型。**与 `Holidays.KINDS` 是同一份事实的两个副本**——
     * 这里不能直接引 `cumulo.core.calendar.Holidays`：它带 `LocalDateResolver`
     * 与 `ZoneId`，而 `core.md` 想保持"纯文本解析"这条边界。
     * 两侧不一致时 `HolidaysTest` 会红。
     */
    private val HOLIDAY_KINDS = setOf("holiday", "workday", "festival")

    /**
     * 解析 `assets/dimensions.md`。
     *
     * 直接复用 [MdImporter] 的维度路径：出厂维度文件与导出产物**格式必须一致**，
     * 否则同一个解析器要分两支，而两支会各自漂移——先是出厂文件读不出月预期，
     * 后来是导出文件丢列，且没人发现。
     */
    fun parseDimensions(text: String): List<MdImporter.ParsedDimension> {
        val parsed = MdImporter.parse(mapOf(Md.FileName.DIMENSIONS to text))
        return parsed.dimensions
    }

    /**
     * 解析 `assets/holidays/<year>.md`。
     *
     * 格式：`front-matter(带 year)` + `| 日期 | 名称 | 类型 |` 表格。
     * 类型有三种：`holiday` / `workday` 改变休息与否，`festival` 只提供名字。
     * 周末由 `Holidays` 按日期算，不落文件。
     */
    fun parseHolidays(text: String, sourceName: String): List<HolidayRow> {
        val out = ArrayList<HolidayRow>()
        var headerChecked = false
        text.lineSequence().forEachIndexed { index, raw ->
            val lineNo = index + 1
            val line = raw.trim()
            if (line.isEmpty() || line == "---" || line.startsWith("#")) return@forEachIndexed
            if (!line.startsWith("|")) return@forEachIndexed
            val cells = MdImporter.splitRow(line)
            if (MdImporter.isSeparator(cells)) {
                return@forEachIndexed
            }
            if (!headerChecked) {
                val actual = cells.map { it.trim() }
                if (actual.size < 3 || actual[0] != HOLIDAY_HEADER[0] ||
                    actual[1] != HOLIDAY_HEADER[1] || actual[2] != HOLIDAY_HEADER[2]
                ) {
                    throw MdFormatException(
                        "$sourceName 第 $lineNo 行：表头应是 | 日期 | 名称 | 类型 |，实际 ${actual.joinToString(" | ")}"
                    )
                }
                headerChecked = true
                return@forEachIndexed
            }
            if (cells.size < 3) {
                throw MdFormatException("$sourceName 第 $lineNo 行：需要 3 列，实际 ${cells.size} 列")
            }
            val date = cells[0].trim()
            if (!DATE_PATTERN.matches(date)) {
                throw MdFormatException("$sourceName 第 $lineNo 行：日期 '$date' 非法（应为 YYYY-MM-DD）")
            }
            val kind = cells[2].trim()
            if (kind !in HOLIDAY_KINDS) {
                throw MdFormatException(
                    "$sourceName 第 $lineNo 行：类型 '$kind' 不认识（只允许 " +
                        HOLIDAY_KINDS.joinToString(" / ") + "）"
                )
            }
            val name = cells[1].trim()
            if (name.isEmpty()) {
                throw MdFormatException("$sourceName 第 $lineNo 行：名称不能为空")
            }
            out += HolidayRow(date, name, kind)
        }
        if (!headerChecked) {
            throw MdFormatException("$sourceName：没找到表头")
        }
        return out
    }

    private val DATE_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")
}
