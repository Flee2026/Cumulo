package cumulo.data.alarm

import androidx.sqlite.db.SupportSQLiteDatabase
import java.lang.reflect.Proxy
import cumulo.core.rules.Constants
import cumulo.core.scheduling.AlarmKind
import cumulo.core.scheduling.AlarmLease
import cumulo.core.scheduling.LeaseRetention
import cumulo.core.scheduling.LeaseState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 失效租约清理的边界与事务契约。
 *
 * `scheduled` 是对账唯一消费的状态，`fired` 承担当日通知节流，两者都不能删；
 * 只有 `cancelled` 是终态且无消费者。断言同时钉住「恰好落在阈值上仍保留」
 * 与「删除失败整体回滚」这两条容易悄悄放宽的规则。
 */
class LeaseCleanupTest {

    private val now = 1_700_000_000_000L
    private val cutoff = LeaseRetention.cutoffUtcMs(now)

    private fun lease(id: Long, state: LeaseState, atMs: Long) = AlarmLease(
        id = id,
        scheduleId = "s1",
        occurrenceId = "occ$id",
        atMs = atMs,
        kind = AlarmKind.EXACT,
        state = state,
    )

    @Test
    fun `保留窗口的阈值是当前时刻减去保留期`() {
        assertEquals(now - Constants.LEASE_RETENTION_MS, cutoff)
        assertEquals(now - 1_000L, LeaseRetention.cutoffUtcMs(now, 1_000L))
    }

    @Test
    fun `只清理窗口外的 cancelled 行`() {
        val leases = listOf(
            lease(1, LeaseState.CANCELLED, cutoff - 1),      // 过期：删
            lease(2, LeaseState.CANCELLED, cutoff),          // 恰好在阈值：留
            lease(3, LeaseState.CANCELLED, now),             // 近期：留
            lease(4, LeaseState.SCHEDULED, cutoff - 1),      // 活跃：永远留
            lease(5, LeaseState.FIRED, cutoff - 1),          // 节流记录：永远留
        )
        assertEquals(listOf(1L), LeaseRetention.staleLeaseIds(leases, cutoff))
    }

    @Test
    fun `近期 cancelled 行必须保留`() {
        assertTrue(LeaseRetention.staleLeaseIds(listOf(lease(9, LeaseState.CANCELLED, now)), cutoff).isEmpty())
    }

    @Test
    fun `没有租约时没有可删的 id`() {
        assertTrue(LeaseRetention.staleLeaseIds(emptyList(), cutoff).isEmpty())
    }

    @Test
    fun `空 id 集合不开事务也不删行`() {
        val fake = FakeDb()
        assertEquals(0, deleteStaleLeases(fake.db, emptyList()))
        assertTrue(fake.calls.isEmpty())
    }

    @Test
    fun `成功路径按 begin delete success end 的顺序提交`() {
        val fake = FakeDb(deleteResult = 2)
        assertEquals(2, deleteStaleLeases(fake.db, listOf(11L, 22L)))
        assertEquals(listOf("begin", "delete", "success", "end"), fake.calls)
        assertEquals("id IN (?,?)", fake.deletes.single().first)
        assertEquals(listOf(11L, 22L), fake.deletes.single().second.toList())
    }

    @Test
    fun `删除抛异常时不标记成功但一定结束事务，返回 0`() {
        val fake = FakeDb(failOnDelete = true)
        assertEquals(0, deleteStaleLeases(fake.db, listOf(7L)))
        assertEquals(listOf("begin", "delete", "end"), fake.calls)
        assertFalse("失败路径不得标记事务成功，否则删掉一半会留下半截状态",
            fake.calls.contains("success"))
    }

    @Test
    fun `超过一批的 id 会分批删除但仍在同一个事务里`() {
        val ids = (1L..501L).toList()
        val fake = FakeDb(deleteResult = 1)
        assertEquals(2, deleteStaleLeases(fake.db, ids))
        assertEquals(2, fake.deletes.size)
        assertEquals(listOf("begin", "delete", "delete", "success", "end"), fake.calls)
        assertEquals(500, fake.deletes[0].second.size)
        assertEquals(1, fake.deletes[1].second.size)
        assertEquals(ids, fake.deletes.flatMap { it.second.toList() })
    }

    /**
     * JVM 单测没有 Android SQLite，用动态代理只实现 `deleteStaleLeases`
     * 真正调用到的四个方法；其余方法不会被触碰。
     */
    private class FakeDb(
        private val deleteResult: Int = 0,
        private val failOnDelete: Boolean = false,
    ) {
        val calls = ArrayList<String>()
        val deletes = ArrayList<Pair<String, Array<out Any?>>>()

        val db: SupportSQLiteDatabase = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            when (method.name) {
                "beginTransaction" -> { calls += "begin"; null }
                "setTransactionSuccessful" -> { calls += "success"; null }
                "endTransaction" -> { calls += "end"; null }
                "delete" -> {
                    calls += "delete"
                    if (failOnDelete) throw IllegalStateException("disk full")
                    deletes += (args!![1] as String) to (args[2] as Array<out Any?>)
                    deleteResult
                }
                else -> defaultValue(method.returnType)
            }
        } as SupportSQLiteDatabase
    }
}

private fun defaultValue(returnType: Class<*>): Any? = when (returnType) {
    java.lang.Integer.TYPE -> 0
    java.lang.Long.TYPE -> 0L
    java.lang.Boolean.TYPE -> false
    else -> null
}
