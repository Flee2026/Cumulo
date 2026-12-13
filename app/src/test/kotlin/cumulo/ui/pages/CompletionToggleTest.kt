package cumulo.ui.pages

import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 完成 / 撤销双向的纯逻辑回归用例。
 *
 * `PageState.setDone` 依赖 `BehaviorSink`、数据库与协程，纯 JVM 单测覆盖不到
 * 落库链路；这里钉住它抽出的三条判定，以及界面读到的完成态投影。
 * 真机上的点击与状态复位仍以 SPEC 的验收矩阵为准。
 */
class CompletionToggleTest {

    private fun item(status: ItemStatus = ItemStatus.PENDING) = Item(
        id = "item",
        kind = ItemKind.TASK,
        taskSubtype = TaskSubtype.TODO,
        title = "气泡",
        status = status,
        createdAt = 0L,
        updatedAt = 0L,
    )

    @Test
    fun `完成键随事件计数变化，撤销后再完成不会命中旧键`() {
        val first = completionOpId(null, 0)
        val afterUndo = completionOpId(null, 2)   // 撤销事件本身也计入 count
        assertEquals("complete:item:0", first)
        assertEquals("complete:item:2", afterUndo)
        assertFalse(first == afterUndo)
    }

    @Test
    fun `习惯实例与一次性条目的完成键前缀与 latestCompletion 的 marker 一致`() {
        assertTrue(completionOpId("occ7", 3).startsWith("complete:occ7:"))
        assertTrue(completionOpId(null, 3).startsWith("complete:item:"))
        assertFalse(completionOpId("occ7", 3) == completionOpId("occ8", 3))
    }

    @Test
    fun `撤销键由目标事件 id 决定，重复点击安全`() {
        assertEquals("undo:evt1", undoOpId("evt1"))
        assertEquals(undoOpId("evt1"), undoOpId("evt1"))
    }

    @Test
    fun `补偿事件不能再撤销一次`() {
        assertTrue(canUndo(mapOf("body" to 3.0, "mind" to 1.0)))
        assertTrue(canUndo(emptyMap()))
        assertFalse("负 delta 是补偿事件，再撤销会回退两遍", canUndo(mapOf("body" to -3.0)))
        assertFalse(canUndo(mapOf("body" to 3.0, "mind" to -1.0)))
    }

    @Test
    fun `一次性条目的完成态取条目本身，完成与撤销双向翻转`() {
        assertTrue(ItemRow(item(ItemStatus.DONE), emptyMap()).isDone)
        assertEquals(ItemStatus.DONE, ItemRow(item(ItemStatus.DONE), emptyMap()).displayStatus)

        val undone = ItemRow(item(ItemStatus.PENDING), emptyMap())
        assertFalse(undone.isDone)
        assertEquals(ItemStatus.PENDING, undone.displayStatus)
    }

    @Test
    fun `习惯当天实例的完成态优先于条目，撤销不影响其他日期`() {
        val doneToday = ItemRow(
            item = item(ItemStatus.PENDING),
            values = emptyMap(),
            occurrenceId = "occ1",
            occurrenceStatus = ItemStatus.DONE,
        )
        assertTrue("完成态按当天实例，不看跨全部日期共享的条目", doneToday.isDone)
        assertEquals(ItemStatus.DONE, doneToday.displayStatus)

        val pendingToday = ItemRow(
            item = item(ItemStatus.DONE),
            values = emptyMap(),
            occurrenceId = "occ2",
            occurrenceStatus = ItemStatus.PENDING,
        )
        assertFalse("昨天做完不该让今天显示为已完成", pendingToday.isDone)
        assertEquals(ItemStatus.PENDING, pendingToday.displayStatus)
    }

    @Test
    fun `同一条习惯撤销实例后完成态立刻回退`() {
        val row = ItemRow(
            item = item(),
            values = emptyMap(),
            occurrenceId = "occ1",
            occurrenceStatus = ItemStatus.DONE,
        )
        assertTrue(row.isDone)
        assertFalse(row.copy(occurrenceStatus = ItemStatus.PENDING).isDone)
    }
}
