package cumulo.core.md

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * 出厂资产与导出文件共用同一套表格语法（见 [MdImporter]）。
 *
 * 这些用例钉住共享 `splitRow` / `isSeparator` 之后的解析行为：转义竖线不能把一列
 * 拆成两列、分隔行不能被当成数据、表头必须逐列核对。资产文件在首装时播种，
 * 解析错了不会崩，只会让日历安静地少几天假 —— 所以必须在 JVM 侧断言。
 */
class MdAssetsTest {

    @Test
    fun `维度出厂文件按导出格式解析`() {
        val text = """
            ---
            version: 3
            exported: 2026-01-01T00:00:00+08:00
            ---
            ## 维度
            | key | 名称 | 顺序 |
            |---|---|---|
            | body | 体质 | 10 |
            | mind | 认知 | 20 |
        """.trimIndent()

        assertEquals(
            listOf(
                MdImporter.ParsedDimension("body", "体质", 10),
                MdImporter.ParsedDimension("mind", "认知", 20),
            ),
            MdAssets.parseDimensions(text),
        )
    }

    @Test
    fun `节假日表跳过 front-matter 与说明，分隔行不算数据，转义竖线还原`() {
        val text = """
            ---
            version: 2
            year: 2026
            ---
            # 2026
            周末不落文件

            | 日期 | 名称 | 类型 |
            |---|---|---|
            | 2026-01-01 | 元旦 | holiday |
            | 2026-02-14 | 情人节\|春节 | festival |
            | 2026-10-10 | 调休上班 | workday |
        """.trimIndent()

        assertEquals(
            listOf(
                MdAssets.HolidayRow("2026-01-01", "元旦", "holiday"),
                MdAssets.HolidayRow("2026-02-14", "情人节|春节", "festival"),
                MdAssets.HolidayRow("2026-10-10", "调休上班", "workday"),
            ),
            MdAssets.parseHolidays(text, "2026.md"),
        )
    }

    @Test
    fun `表头逐列核对，非法类型与缺表头都报错而不是静默放行`() {
        assertThrows(MdFormatException::class.java) {
            MdAssets.parseHolidays("| 日期 | 名称 | 种类 |\n|---|---|---|", "bad.md")
        }
        assertThrows(MdFormatException::class.java) {
            MdAssets.parseHolidays(
                "| 日期 | 名称 | 类型 |\n|---|---|---|\n| 2026-01-01 | 元旦 | vacation |",
                "bad.md",
            )
        }
        assertThrows(MdFormatException::class.java) {
            MdAssets.parseHolidays("没有表格", "bad.md")
        }
    }
}
