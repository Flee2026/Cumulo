package cumulo.core.order

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TodoOrderTest {

    private val ids = listOf("a", "b", "c", "d")

    @Test
    fun `向下移动落到目标索引`() {
        assertEquals(listOf("b", "c", "a", "d"), TodoOrder.move(ids, 0, 2))
    }

    @Test
    fun `向上移动落到目标索引`() {
        assertEquals(listOf("a", "d", "b", "c"), TodoOrder.move(ids, 3, 1))
    }

    @Test
    fun `目标越界时夹到两端`() {
        assertEquals(listOf("b", "c", "d", "a"), TodoOrder.move(ids, 0, 99))
        assertEquals(listOf("d", "a", "b", "c"), TodoOrder.move(ids, 3, -5))
    }

    @Test
    fun `原地移动与非法起点原样返回`() {
        assertEquals(ids, TodoOrder.move(ids, 1, 1))
        assertEquals(ids, TodoOrder.move(ids, -1, 2))
        assertEquals(listOf("only"), TodoOrder.move(listOf("only"), 0, 0))
    }

    @Test
    fun `不修改输入列表`() {
        val input = ids.toList()
        TodoOrder.move(input, 0, 3)
        assertEquals(ids, input)
    }
}
