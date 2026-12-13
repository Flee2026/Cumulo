package cumulo.core.notification

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotificationActionsTest {

    @Test
    fun `所有动作的 intent action 两两不同`() {
        val actions = NotifyAction.entries.map { it.intentAction }
        assertEquals(4, actions.size)
        assertEquals(actions.size, actions.toSet().size, "intent action 撞车会让两个按钮落到同一个 Receiver：$actions")
    }

    @Test
    fun `气泡通知恰好三个按钮且顺序固定`() {
        assertEquals(
            listOf(NotifyAction.START, NotifyAction.SNOOZE, NotifyAction.SKIP),
            NotificationActions.actionsFor(NotifyTarget.BUBBLE),
        )
    }

    @Test
    fun `稍后只有一个按钮，不拆档位`() {
        assertEquals(
            1, NotificationActions.actionsFor(NotifyTarget.BUBBLE).count { it == NotifyAction.SNOOZE },
        )
    }

    @Test
    fun `按钮文案全部干净`() {
        for (a in NotifyAction.entries) {
            val label = NotificationActions.labelOf(a)
            assertTrue(
                NotificationCopy.lint(label).isEmpty(),
                "「$label」违反非游戏化铁律：${NotificationCopy.lint(label)}",
            )
        }
    }

    @Test
    fun `通知只指向气泡，空 id 构造即报错`() {
        assertEquals(listOf(NotifyTarget.BUBBLE), NotifyTarget.entries.toList())
        assertThrows(IllegalArgumentException::class.java) {
            NotifyPayload(NotifyTarget.BUBBLE, "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            NotifyPayload(NotifyTarget.BUBBLE, "   ")
        }
    }
}
