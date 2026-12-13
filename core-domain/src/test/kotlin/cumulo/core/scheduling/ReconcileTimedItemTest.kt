package cumulo.core.scheduling

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 一次性任务的闹钟对账：没有 schedule / occurrence 行，只用 `item:<id>` 键。 */
class ReconcileTimedItemTest {

    private companion object {
        const val NOW = 1_000_000_000_000L
        const val LATER = NOW + 3_600_000L

        fun item(
            id: String = "i1",
            atMs: Long = LATER,
        ) = TimedItem(
            itemId = id,
            atMs = atMs,
            localDate = "2027-09-20",
            localMinute = 600,
        )

        fun lease(
            itemId: String = "i1",
            atMs: Long = LATER,
            kind: AlarmKind = AlarmKind.EXACT,
            id: Long = 1,
            state: LeaseState = LeaseState.SCHEDULED,
        ) = AlarmLease(
            id = id,
            scheduleId = null,
            occurrenceId = ItemAlarmIds.of(itemId),
            atMs = atMs,
            kind = kind,
            state = state,
        )

        fun input(
            items: List<TimedItem>,
            leases: List<AlarmLease> = emptyList(),
            mode: ReconcileMode = ReconcileMode.WARM,
            exact: Boolean = true,
        ) = ReconcileInput(
            schedules = emptyList(),
            leases = leases,
            nowUtcMs = NOW,
            mode = mode,
            canUseExact = exact,
            timedItems = items,
        )

        fun register(actions: List<ReconcileAction>) =
            actions.filterIsInstance<ReconcileAction.RegisterItem>()

        fun cancel(actions: List<ReconcileAction>) =
            actions.filterIsInstance<ReconcileAction.CancelItem>()
    }

    @Test
    fun `未来 item 无租约 - 注册精确闹钟`() {
        val actions = Reconcile.planTimedItems(input(listOf(item())))
        assertEquals(
            listOf(ReconcileAction.RegisterItem("i1", LATER, AlarmKind.EXACT)),
            actions,
        )
    }

    @Test
    fun `无精确权限 - 降级窗口`() {
        val actions = Reconcile.planTimedItems(input(listOf(item()), exact = false))
        assertEquals(listOf(AlarmKind.WINDOW), register(actions).map { it.kind })
    }

    @Test
    fun `WARM 相同租约 - 空动作`() {
        val actions = Reconcile.planTimedItems(
            input(listOf(item()), listOf(lease())),
        )
        assertTrue(actions.isEmpty(), "同一份输入再跑一次不该产生动作")
    }

    @Test
    fun `COLD 相同租约 - 取消后重注册`() {
        for (mode in listOf(ReconcileMode.COLD, ReconcileMode.REOPEN)) {
            val actions = Reconcile.planTimedItems(input(listOf(item()), listOf(lease()), mode))
            assertEquals(1, cancel(actions).size)
            assertEquals(1, register(actions).size)
            assertTrue(actions.indexOfFirst { it is ReconcileAction.CancelItem } <
                actions.indexOfFirst { it is ReconcileAction.RegisterItem })
        }
    }

    @Test
    fun `时刻变化 - 先取消再注册`() {
        val actions = Reconcile.planTimedItems(
            input(listOf(item(atMs = LATER + 60_000)), listOf(lease())),
        )
        assertEquals(listOf(1L), cancel(actions).map { it.leaseId })
        assertEquals(listOf(LATER + 60_000), register(actions).map { it.atMs })
    }

    @Test
    fun `已不在 timedItems 的旧租约被取消`() {
        val actions = Reconcile.planTimedItems(
            input(emptyList(), listOf(lease(itemId = "gone"))),
        )
        assertEquals(listOf("gone"), cancel(actions).map { it.itemId })
        assertTrue(register(actions).isEmpty())
    }

    @Test
    fun `WARM 到时后保留等待投递的窗口闹钟`() {
        val at = NOW - 180_000L
        for (mode in listOf(ReconcileMode.WARM, ReconcileMode.REOPEN)) {
            val actions = Reconcile.planTimedItems(input(
                listOf(item(atMs = at)), listOf(lease(atMs = at, kind = AlarmKind.WINDOW)), mode,
            ))
            assertTrue(actions.isEmpty(), "授予精确权限也不应取消尚待投递的窗口闹钟")
        }
    }

    @Test
    fun `WARM 到时后条目已移除仍取消闹钟`() {
        val actions = Reconcile.planTimedItems(
            input(emptyList(), listOf(lease(atMs = NOW - 180_000L, kind = AlarmKind.WINDOW))),
        )
        assertEquals(listOf(1L), cancel(actions).map { it.leaseId })
        assertTrue(register(actions).isEmpty())
    }

    @Test
    fun `COLD 过期 item 不重注册并取消旧租约`() {
        val actions = Reconcile.planTimedItems(
            input(listOf(item(atMs = NOW)), listOf(lease(atMs = NOW)), ReconcileMode.COLD),
        )
        assertTrue(register(actions).isEmpty())
        assertEquals(1, cancel(actions).size)
    }

    @Test
    fun `没有已登记租约的过期 item 不补发`() {
        assertTrue(Reconcile.planTimedItems(input(listOf(item(atMs = NOW)))).isEmpty())
    }

    @Test
    fun `重复的相同租约只保留一条`() {
        val actions = Reconcile.planTimedItems(
            input(
                listOf(item()),
                listOf(lease(id = 1), lease(id = 2), lease(id = 3)),
            ),
        )
        assertTrue(register(actions).isEmpty())
        assertEquals(listOf(2L, 3L), cancel(actions).map { it.leaseId }.sorted())
    }

    @Test
    fun `item 键可逆且不吞普通 occurrence`() {
        assertEquals("item:abc", ItemAlarmIds.of("abc"))
        assertEquals("abc", ItemAlarmIds.itemIdOf("item:abc"))
        assertNull(ItemAlarmIds.itemIdOf("s1#19"))
        assertNull(ItemAlarmIds.itemIdOf("item:"))
    }
}
