// 计划表要能粘贴 Markdown、增删行列、改单元格。
package cumulo.core.plan

/** 计划表某一列的水平对齐（Markdown 对齐行的 `:---` / `:---:` / `---:`）。 */
enum class PlanAlign { START, CENTER, END }

/**
 * 计划条目里的一张**小表格**。
 *
 * ### 为什么存进 `items.note` 的一行自定义编码，而不是新表
 *
 * 表格的行列数由用户随手增减（2×2 起步，可能到 10×6），为它建
 * `plan_tables` + `plan_cells` 两张表意味着：每张表要迁移、要锁序、要进导出的
 * 五份 md、要参与 `ClearData` 的清理清单——而它服务的只是"一个计划有几行几列"。
 * 这里存的是一张表在 `plans.md` 的**同一个单元格**里，所以它天然随导出/导入往返，
 * 不需要动 schema，也不需要第六个导出文件。
 *
 * 代价是**可读性**：`items.note` 里那一行不是人眼友好的。所以导出到 md 时
 * 它落在「表格」列里，用户手改 md 时看到的是同一行编码——
 * 手改一张表格的编码确实别扭，但比"多了两张表、三处迁移、五处导出"便宜。
 *
 * ### 编码：`mpt2|` + 对齐码 + `|` + 表头 + `;` + 行…
 * - 前缀 `mpt2` 让"这行是不是表格"成为一个**显式判断**，而不是靠猜格式；
 * - 对齐码每列一个字符（`L`/`C`/`R`），让对齐随导出/导入往返；
 *   旧数据仍是 `mpt1|`，解码时按全 `START` 处理；
 * - 表头与行都用 `|` 分隔、行之间用 `;`；
 * - 单元格里的 `\` `|` `;` 与换行按固定顺序转义（见 [escape]），
 *   于是它一定能塞进 `plans.md` 的一个单元格而不被拆列。
 *
 * 不能直接用 Markdown 表格文本当存储：那要么重复存一份表头，要么
 * "表格里含 `|`"与"列分隔符"无法区分。
 */
data class PlanTable(
    val columns: List<String>,
    val rows: List<List<String>>,
    val alignments: List<PlanAlign> = List(columns.size) { PlanAlign.START },
) {

    init {
        require(columns.isNotEmpty()) { "计划表至少要有一列" }
        require(rows.all { it.size == columns.size }) {
            "每行的单元格数必须等于列数：列数=${columns.size}，" +
                "行宽=${rows.map { it.size }}"
        }
        require(alignments.size == columns.size) {
            "对齐数必须等于列数：列数=${columns.size}，对齐数=${alignments.size}"
        }
    }

    fun cell(row: Int, column: Int): String = rows.getOrElse(row) { emptyList() }
        .getOrElse(column) { "" }

    fun withCell(row: Int, column: Int, value: String): PlanTable {
        if (row !in rows.indices || column !in columns.indices) return this
        val next = rows.map { it.toMutableList() }.toMutableList()
        next[row][column] = value
        return copy(rows = next.map { it.toList() })
    }

    /** 在 `index` 之后插入一整行空单元格；越界返回原表。 */
    fun insertRowAfter(index: Int): PlanTable {
        if (index !in rows.indices) return this
        val next = rows.toMutableList()
        next.add(index + 1, List(columns.size) { "" })
        return copy(rows = next.map { it.toList() })
    }

    /** 删一行。**至少留一行**——0 行的表在界面上没有可点的地方，等于消失。 */
    fun removeRow(index: Int): PlanTable =
        if (rows.size <= 1 || index !in rows.indices) this
        else copy(rows = rows.filterIndexed { i, _ -> i != index })

    /** 在 `index` 之后插入一列；越界返回原表。名字按"列N"自动取。 */
    fun insertColumnAfter(index: Int): PlanTable {
        if (index !in columns.indices) return this
        return copy(
            columns = columns.toMutableList().apply { add(index + 1, nextColumnName()) },
            rows = rows.map { r ->
                r.toMutableList().apply { add(index + 1, "") }.toList()
            },
            alignments = alignments.toMutableList()
                .apply { add(index + 1, PlanAlign.START) }
                .toList(),
        )
    }

    private fun nextColumnName(): String {
        var n = columns.size + 1
        val used = columns.toSet()
        while ("列$n" in used) n++
        return "列$n"
    }

    /** 删一列。**至少留一列**，理由与 [removeRow] 相同。 */
    fun removeColumn(index: Int): PlanTable =
        if (columns.size <= 1 || index !in columns.indices) this
        else copy(
            columns = columns.filterIndexed { i, _ -> i != index },
            rows = rows.map { r -> r.filterIndexed { i, _ -> i != index } },
            alignments = alignments.filterIndexed { i, _ -> i != index },
        )

    /** 表头改名。空名保留旧值（表头为空时整列无法被读）。 */
    fun withColumnName(index: Int, name: String): PlanTable {
        if (index !in columns.indices) return this
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return this
        return copy(columns = columns.mapIndexed { i, old -> if (i == index) trimmed else old })
    }

    /**
     * 存储编码：`mpt2|<对齐码>|<表头>;<行>…`。
     *
     * 对齐码每列一个字符（`L`/`C`/`R`），与表头用 `|` 隔开、与列同宽。
     * 旧数据仍是 `mpt1|`（无对齐段），解码时按全 `START` 处理。
     */
    fun encode(): String = buildString {
        append(PREFIX)
        append(alignments.joinToString("") { alignCode(it) })
        append(CELL_SEP)
        append(columns.joinToString(CELL_SEP) { escape(it) })
        for (r in rows) {
            append(ROW_SEP)
            append(r.joinToString(CELL_SEP) { escape(it) })
        }
    }

    /**
     * 导出成 Markdown 表格文本：表头行 + 对齐行 + 数据行。
     *
     * 这一份是给人看/手改的，与 [encode] 的存储编码不是同一个格式。
     */
    fun toMarkdown(): String = buildString {
        append("| ")
        append(columns.joinToString(" | ") { escapeMarkdownCell(it) })
        append(" |\n")
        append("| ")
        append(alignments.joinToString(" | ") { alignMarkdown(it) })
        append(" |")
        for (r in rows) {
            append('\n')
            append("| ")
            append(r.joinToString(" | ") { escapeMarkdownCell(it) })
            append(" |")
        }
    }

    companion object {
        const val PREFIX = "mpt2|"
        const val PREFIX_V1 = "mpt1|"
        private const val CELL_SEP = "|"
        private const val ROW_SEP = ";"
        private val SEPARATOR_CELL = Regex("^:?-+:?$")

        /** 默认表：`rows × columns` 的空单元格，表头 `列1…列N`。 */
        fun default(rows: Int = 2, columns: Int = 2): PlanTable {
            val cols = (1..columns.coerceAtLeast(1)).map { "列$it" }
            val body = List(rows.coerceAtLeast(1)) { List(cols.size) { "" } }
            return PlanTable(columns = cols, rows = body)
        }

        /**
         * 解码。**既不是 `mpt2|` 也不是 `mpt1|` 前缀时返回 `null`**——调用方据此区分
         * "这条计划没有表格"与"表格解不出来"。两种情况在界面上都显示默认空表，
         * 但只有后者需要留下痕迹（脏数据不该静默变成一张 2×2）。
         *
         * `mpt2` 的第一个 `|` 前是对齐码（每列一个字符）。长度对不上列数时
         * 整表回落全 `START`——宁可丢对齐，也不能因为一个坏字符打不开表。
         */
        fun decode(raw: String?): PlanTable? {
            val text = raw?.trim().orEmpty()
            val body: String
            val alignCodes: String
            when {
                text.startsWith(PREFIX) -> {
                    val rest = text.removePrefix(PREFIX)
                    val sep = rest.indexOf(CELL_SEP)
                    if (sep < 0) return null
                    alignCodes = rest.substring(0, sep)
                    body = rest.substring(sep + 1)
                }
                text.startsWith(PREFIX_V1) -> {
                    alignCodes = ""
                    body = text.removePrefix(PREFIX_V1)
                }
                else -> return null
            }
            val parts = splitUnescaped(body, ROW_SEP[0])
            val header = parts.firstOrNull()?.let { splitUnescaped(it, CELL_SEP[0]) }
                ?: return null
            val rawColumns = header.map { unescape(it) }
            if (rawColumns.isEmpty() || rawColumns.all { it.isBlank() }) return null
            val rawRows = parts.drop(1).map { line ->
                val cells = splitUnescaped(line, CELL_SEP[0]).map { unescape(it) }
                // 行宽不齐（手改出错的编码）按列数对齐：少补空、多截断。
                // 抛异常会让"一条坏表"变成"整个计划页打不开"。
                List(rawColumns.size) { i -> cells.getOrElse(i) { "" } }
            }

            // 旧数据可能把对齐行直接当成了表头（`mpt1|:-:|:-:|:-:;4|5|6`），
            // 也可能把对齐行留在第一行数据里。两者都归一化成"表头 + 对齐"，
            // 否则界面上会原样显示 `:-:`。
            var columns = rawColumns
            var alignments = if (alignCodes.length == rawColumns.size) {
                alignCodes.map { fromAlignCode(it) }
            } else {
                List(rawColumns.size) { PlanAlign.START }
            }
            var rows = rawRows
            if (columns.all { isSeparatorCell(it) }) {
                alignments = columns.map { alignOf(it) }
                columns = columns.indices.map { "列${it + 1}" }
            } else {
                val first = rows.firstOrNull()
                if (first != null && first.size == columns.size && first.all { isSeparatorCell(it) }) {
                    alignments = first.map { alignOf(it) }
                    rows = rows.drop(1)
                }
            }
            return PlanTable(
                columns = columns,
                rows = if (rows.isEmpty()) listOf(List(columns.size) { "" }) else rows,
                alignments = alignments,
            )
        }

        /**
         * 从一段 Markdown 文本里取出**第一张管道表格**。
         *
         * 场景是"用户从别处复制一张表粘进来"。规则：
         * - 只认 `trim()` 后以 `|` 开头的行；
         * - 首行是表头，**首尾空单元格原样保留**（否则整列会静默左移）；
         * - 第二行若每个单元格都是 `:?-+:?` 且列数相同，则是对齐行：消费掉，
         *   不进入数据行；否则它仍是一条普通数据行；
         * - 单元格首尾空白去掉，行宽按表头补齐/截断；
         * - 没有任何 `|` 行 → `null`（调用方退回"行数 × 列数"的空表）。
         *
         * 不做"猜分隔符"（`\t`/`,`）：猜错时的结果是一张错位的表，
         * 而错位比"没识别出来"更难发现。
         */
        fun parseMarkdown(text: String): PlanTable? {
            val lines = text.lines().map { it.trim() }.filter { it.startsWith("|") }
            if (lines.isEmpty()) return null
            val header = splitPipeRow(lines.first())
            if (header.isEmpty() || header.all { it.isBlank() || isSeparatorCell(it) }) return null
            val rest = lines.drop(1)
            val alignRow = rest.firstOrNull()
                ?.let { splitPipeRow(it) }
                ?.takeIf { cells -> cells.size == header.size && cells.all { isSeparatorCell(it) } }
            val alignments = alignRow?.map { alignOf(it) }
                ?: List(header.size) { PlanAlign.START }
            val dataLines = if (alignRow == null) rest else rest.drop(1)
            val body = dataLines.map { line ->
                val cells = splitPipeRow(line)
                List(header.size) { i -> cells.getOrElse(i) { "" } }
            }
            return PlanTable(
                columns = header.mapIndexed { i, name -> name.ifBlank { "列${i + 1}" } },
                rows = if (body.isEmpty()) listOf(List(header.size) { "" }) else body,
                alignments = alignments,
            )
        }

        /** 切一行管道表格。`\|` 与 `\\` 不切分，并还原成 `|` / `\`。 */
        private fun splitPipeRow(line: String): List<String> {
            var body = line.trim()
            if (body.startsWith("|")) body = body.substring(1)
            if (body.endsWith("|") && !isEscapedAt(body, body.length - 1)) {
                body = body.substring(0, body.length - 1)
            }
            val out = ArrayList<String>()
            val sb = StringBuilder()
            var i = 0
            while (i < body.length) {
                val c = body[i]
                when {
                    c == '\\' && i + 1 < body.length &&
                        (body[i + 1] == '|' || body[i + 1] == '\\') -> {
                        sb.append(body[i + 1])
                        i += 2
                    }
                    c == '|' -> {
                        out.add(sb.toString().trim())
                        sb.clear()
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            out.add(sb.toString().trim())
            return out
        }

        /** 该位置上的字符是否被前一个反斜杠转义（连续反斜杠取奇偶）。 */
        private fun isEscapedAt(text: String, index: Int): Boolean {
            var n = 0
            var i = index - 1
            while (i >= 0 && text[i] == '\\') {
                n++
                i--
            }
            return n % 2 == 1
        }

        private fun isSeparatorCell(cell: String): Boolean = SEPARATOR_CELL.matches(cell)

        /** 对齐行单元格 → [PlanAlign]：两边冒号居中，仅左冒号左对齐，仅右冒号右对齐。 */
        private fun alignOf(cell: String): PlanAlign {
            val left = cell.startsWith(":")
            val right = cell.endsWith(":")
            return when {
                left && right -> PlanAlign.CENTER
                right -> PlanAlign.END
                else -> PlanAlign.START
            }
        }

        private fun alignCode(align: PlanAlign): String = when (align) {
            PlanAlign.START -> "L"
            PlanAlign.CENTER -> "C"
            PlanAlign.END -> "R"
        }

        private fun fromAlignCode(code: Char): PlanAlign = when (code) {
            'C' -> PlanAlign.CENTER
            'R' -> PlanAlign.END
            else -> PlanAlign.START
        }

        private fun alignMarkdown(align: PlanAlign): String = when (align) {
            PlanAlign.START -> ":---"
            PlanAlign.CENTER -> ":---:"
            PlanAlign.END -> "---:"
        }

        /** Markdown 单元格里只有 `\` 与 `|` 会破坏列结构。 */
        private fun escapeMarkdownCell(cell: String): String = cell
            .replace("\\", "\\\\")
            .replace("|", "\\|")

        /** 按未转义的分隔符切分。`\` 会吃掉下一个字符，所以 `\;` 不切断。 */
        private fun splitUnescaped(text: String, sep: Char): List<String> {
            val out = ArrayList<String>()
            val sb = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    c == '\\' && i + 1 < text.length -> {
                        sb.append(c).append(text[i + 1])
                        i += 2
                    }
                    c == sep -> {
                        out.add(sb.toString())
                        sb.clear()
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            out.add(sb.toString())
            return out
        }

        /**
         * 转义。顺序固定：先 `\`（否则刚加的转义符会被再转义一次），
         * 再 `|` 与 `;`，最后换行（`\n` 在 markdown 表格单元格里会被折行，撑坏列对齐）。
         */
        private fun escape(cell: String): String = cell
            .replace("\\", "\\\\")
            .replace("|", "\\|")
            .replace(";", "\\;")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")

        /** 反转义。`\n`（两字符）要还原成真正的换行，其余 `\x` 还原成 `x`。 */
        private fun unescape(cell: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < cell.length) {
                val c = cell[i]
                if (c == '\\' && i + 1 < cell.length) {
                    val next = cell[i + 1]
                    sb.append(if (next == 'n') '\n' else next)
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
    }
}