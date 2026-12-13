package cumulo.data

import cumulo.core.md.MdFormatException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownVersionTest {

    @Test
    fun `读取顶层版本`() {
        assertEquals(3, markdownVersion("---\nversion: 3\nexported: x\n---\n## 待办\n"))
        assertEquals(2, markdownVersion("---\nversion: 2\nkind: tasks\n---\n"))
    }

    @Test
    fun `没有版本时放行`() {
        assertNull(markdownVersion("## 待办\n| 标题 |\n"))
    }

    @Test
    fun `导出时间戳带时区偏移`() {
        assertTrue(
            exportTimestamp().matches(
                Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}[+-]\d{2}:\d{2}"""),
            ),
        )
    }

    @Test
    fun `版本不是整数时报错`() {
        try {
            markdownVersion("---\nversion: latest\n---\n")
            throw AssertionError("应当拒绝非整数版本")
        } catch (expected: MdFormatException) {
            // expected
        }
    }
}
