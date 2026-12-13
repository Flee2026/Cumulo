package cumulo.core.notification

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotificationCopyTest {

    @Test
    fun `典型违规文案确实被拦下`() {
        assertTrue(NotificationCopy.lint("快去完成今天的任务！").isNotEmpty(), "催促+感叹号应被拦下")
        assertTrue(NotificationCopy.lint("建议你先做阅读").isNotEmpty(), "建议+顺序应被拦下")
        assertTrue(NotificationCopy.lint("加油，就差一点了").isNotEmpty(), "情绪激励应被拦下")
    }

    @Test
    fun `感叹号全禁`() {
        assertTrue(NotificationCopy.lint("已连续 7 天!").isNotEmpty(), "半角感叹号应被拦下")
        assertTrue(NotificationCopy.lint("已连续 7 天！").isNotEmpty(), "全角感叹号应被拦下")
    }

    @Test
    fun `纯陈述文案不被误伤`() {
        assertTrue(NotificationCopy.lint("已连续 7 天").isEmpty(), "纯陈述不应被拦")
        assertTrue(NotificationCopy.lint("15:00 体检预约").isEmpty(), "纯陈述不应被拦")
    }
}
