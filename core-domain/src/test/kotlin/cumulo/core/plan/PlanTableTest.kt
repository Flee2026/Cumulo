package cumulo.core.plan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 计划表的 Markdown 解析/编码与对齐。
 *
 * 这些用例钉住两条曾经出错的行为：
 * - `|:-:|:-:|` 是对齐行，**不能**当成数据行显示出来；
 * - 表头首尾的空单元格必须保留，否则整列会静默左移（「顶行没显示」）。
 */
class PlanTableTest {

    @Test
    fun `Life 风格表格解析出对齐且分隔行不进入数据`() {
        val md = """
            |周|章|学习内容|
            |:-:|:-:|:-:|
            |1|1|Introduction|
            |1|2|CTF|
        """.trimIndent()

        val table = PlanTable.parseMarkdown(md)!!
        assertEquals(listOf("周", "章", "学习内容"), table.columns)
        assertEquals(
            listOf(listOf("1", "1", "Introduction"), listOf("1", "2", "CTF")),
            table.rows,
        )
        assertEquals(
            listOf(PlanAlign.CENTER, PlanAlign.CENTER, PlanAlign.CENTER),
            table.alignments,
        )
        assertTrue(table.rows.none { row -> row.any { it.contains(":-:") } })
    }

    @Test
    fun `四种对齐写法都被识别`() {
        val md = """
            |A|B|C|D|
            |:-|-:|:---:|---|
            |a|b|c|d|
        """.trimIndent()

        val table = PlanTable.parseMarkdown(md)!!
        assertEquals(4, table.columns.size)
        assertEquals(
            listOf(PlanAlign.START, PlanAlign.END, PlanAlign.CENTER, PlanAlign.START),
            table.alignments,
        )
        assertEquals(listOf(listOf("a", "b", "c", "d")), table.rows)
    }

    @Test
    fun `第二行不是对齐行时仍作为数据行`() {
        val md = """
            |A|B|
            |1|2|
        """.trimIndent()

        val table = PlanTable.parseMarkdown(md)!!
        assertEquals(listOf(listOf("1", "2")), table.rows)
        assertEquals(List(2) { PlanAlign.START }, table.alignments)
    }

    @Test
    fun `表头首尾空单元格保留而不是被裁掉`() {
        val md = """
            ||B||
            |---|---|---|
            |x|y|z|
        """.trimIndent()

        val table = PlanTable.parseMarkdown(md)!!
        // 空白表头按列号补名，但列本身仍存在。
        assertEquals(listOf("列1", "B", "列3"), table.columns)
        assertEquals(listOf(listOf("x", "y", "z")), table.rows)
        assertEquals(3, table.alignments.size)
    }

    @Test
    fun `表头全部空白返回 null`() {
        assertNull(PlanTable.parseMarkdown("| | |\n|---|---|"))
        assertNull(PlanTable.parseMarkdown("没有表格的文本"))
    }

    @Test
    fun `toMarkdown 往返保留对齐与内容`() {
        val table = PlanTable(
            columns = listOf("左", "中", "右", "含|竖线"),
            rows = listOf(listOf("a", "b", "c", "d\\e")),
            alignments = listOf(
                PlanAlign.START,
                PlanAlign.CENTER,
                PlanAlign.END,
                PlanAlign.CENTER,
            ),
        )

        val md = table.toMarkdown()
        assertTrue(md.contains("| :--- | :---: | ---: | :---: |"))
        assertEquals(table, PlanTable.parseMarkdown(md))
    }

    @Test
    fun `旧编码把对齐行当表头时归一化为空表头`() {
        val table = PlanTable.decode("mpt1|:-:|:-:|:-:;4|5|6")!!
        assertEquals(listOf("列1", "列2", "列3"), table.columns)
        assertEquals(listOf(listOf("4", "5", "6")), table.rows)
        assertEquals(
            listOf(PlanAlign.CENTER, PlanAlign.CENTER, PlanAlign.CENTER),
            table.alignments,
        )
    }

    @Test
    fun `没有表头只有对齐行时解析失败`() {
        assertNull(PlanTable.parseMarkdown("|:-:|:-:|\n|4|5|"))
    }

    @Test
    fun `旧编码把对齐行留在数据首行时被消费`() {
        val table = PlanTable.decode("mpt1|A|B;:-:|:-:|;1|2")!!
        assertEquals(listOf("A", "B"), table.columns)
        assertEquals(listOf(listOf("1", "2")), table.rows)
        assertEquals(listOf(PlanAlign.CENTER, PlanAlign.CENTER), table.alignments)
    }

    @Test
    fun `mpt1 旧编码解码为全 START`() {
        val table = PlanTable.decode("mpt1|列1|列2;a|b")!!
        assertEquals(listOf("列1", "列2"), table.columns)
        assertEquals(listOf(listOf("a", "b")), table.rows)
        assertEquals(listOf(PlanAlign.START, PlanAlign.START), table.alignments)
    }

    @Test
    fun `mpt2 编码往返保留对齐`() {
        val table = PlanTable(
            columns = listOf("列1", "列2", "列3"),
            rows = listOf(listOf("a", "b", "c")),
            alignments = listOf(PlanAlign.START, PlanAlign.CENTER, PlanAlign.END),
        )

        val encoded = table.encode()
        assertTrue(encoded.startsWith("mpt2|LCR|"))
        assertEquals(table, PlanTable.decode(encoded))
    }

    @Test
    fun `mpt2 对齐码长度不匹配时回落全 START`() {
        val table = PlanTable.decode("mpt2|LL|列1|列2;a|b")!!
        assertEquals(listOf(PlanAlign.START, PlanAlign.START), table.alignments)
    }

    @Test
    fun `未知前缀与空值解码为 null`() {
        assertNull(PlanTable.decode(null))
        assertNull(PlanTable.decode(""))
        assertNull(PlanTable.decode("mpt9|a|b"))
        assertNull(PlanTable.decode("mpt2|LC"))
    }

    @Test
    fun `插入与删除行列后对齐数等于列数且位置正确`() {
        var table = PlanTable.default()
        assertEquals(table.columns.size, table.alignments.size)

        val withColumn = table.insertColumnAfter(0)
        assertEquals(table.columns.size + 1, withColumn.columns.size)
        assertEquals(table.alignments.size + 1, withColumn.alignments.size)
        assertEquals("列3", withColumn.columns[1])
        assertEquals(listOf("列1", "列3", "列2"), withColumn.columns)
        assertTrue(withColumn.rows.all { it[1].isEmpty() })
        assertEquals(PlanAlign.START, withColumn.alignments[1])

        val withRow = table.insertRowAfter(0)
        assertEquals(table.rows.size + 1, withRow.rows.size)
        assertEquals(2, withRow.rows[1].size)
        assertTrue(withRow.rows[1].all { it.isEmpty() })

        // 越界不增行/列。
        assertEquals(table, table.insertRowAfter(-1))
        assertEquals(table, table.insertColumnAfter(99))

        table = PlanTable(
            columns = listOf("A", "B", "C"),
            rows = listOf(listOf("1", "2", "3")),
            alignments = listOf(PlanAlign.START, PlanAlign.CENTER, PlanAlign.END),
        )
        val removed = table.removeColumn(1)
        assertEquals(2, removed.columns.size)
        assertEquals(listOf(PlanAlign.START, PlanAlign.END), removed.alignments)
        assertEquals(listOf(listOf("1", "3")), removed.rows)

        // 至少保留一列/一行。
        assertFalse(PlanTable(listOf("A"), listOf(listOf("1"))).removeColumn(0).columns.isEmpty())
        assertFalse(PlanTable(listOf("A"), listOf(listOf("1"))).removeRow(0).rows.isEmpty())
    }

    @Test
    fun `对齐数必须等于列数`() {
        assertThrows(IllegalArgumentException::class.java) {
            PlanTable(
                columns = listOf("A", "B"),
                rows = listOf(listOf("1", "2")),
                alignments = listOf(PlanAlign.START),
            )
        }
    }
}