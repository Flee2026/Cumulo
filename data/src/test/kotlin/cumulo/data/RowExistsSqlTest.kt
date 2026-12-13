package cumulo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * 导入落库的判重 SQL。
 *
 * 真机上曾因把主键列名写死成 `id` 而崩：导入含维度数值的条目时
 * 执行 `SELECT 1 FROM dimensions WHERE id = ?`，SQLite 报
 * `no such column: id`。干跑报告只读、不预演落库，所以静态检查发现不了。
 */
class RowExistsSqlTest {

    @Test
    fun `items 用 id 判重`() {
        assertEquals("SELECT 1 FROM items WHERE id = ? LIMIT 1", rowExistsSql("items"))
    }

    @Test
    fun `dimensions 用 key 判重`() {
        val sql = rowExistsSql("dimensions")
        assertEquals("SELECT 1 FROM dimensions WHERE key = ? LIMIT 1", sql)
        assertTrue("dimensions 没有 id 列", !sql.contains("WHERE id"))
    }

    @Test
    fun `未登记的表直接报错而不是拼出错误 SQL`() {
        assertThrows(IllegalStateException::class.java) { rowExistsSql("behavior_events") }
    }

    @Test
    fun `映射覆盖所有判重表`() {
        assertEquals(setOf("items", "dimensions"), UPSERT_KEY_COLUMN.keys)
    }
}
