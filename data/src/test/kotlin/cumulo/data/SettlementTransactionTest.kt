package cumulo.data

import androidx.sqlite.db.SupportSQLiteDatabase
import java.lang.reflect.Proxy
import cumulo.core.command.Command
import cumulo.core.command.DeleteItem
import cumulo.core.transaction.TxStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettlementTransactionTest {

    @Test
    fun `批量成功只开启提交和结束一次事务`() {
        val fake = FakeDb()
        val commands = listOf(DeleteItem("first"), DeleteItem("second"))
        val writes = ArrayList<Pair<Int, Command>>()

        assertTrue(SettlementTransaction(fake.db).executeBatch(commands) { index, command, step ->
            if (step == TxStep.WRITE_EVENT) writes += index to command
        })

        assertEquals(listOf("foreignKeys", "begin", "success", "end"), fake.calls)
        assertEquals(commands.mapIndexed { index, command -> index to command }, writes)
    }

    @Test
    fun `第二条命令失败不标记成功但一定结束事务`() {
        val fake = FakeDb()
        val commands = listOf(DeleteItem("first"), DeleteItem("second"), DeleteItem("third"))
        val writes = ArrayList<Int>()
        val failure = IllegalStateException("disk full")

        val thrown = runCatching {
            SettlementTransaction(fake.db).executeBatch(commands) { index, _, step ->
                if (step == TxStep.WRITE_EVENT) {
                    writes += index
                    if (index == 1) throw failure
                }
            }
        }.exceptionOrNull()

        assertSame(failure, thrown)
        assertEquals(listOf(0, 1), writes)
        assertEquals(listOf("foreignKeys", "begin", "end"), fake.calls)
    }

    @Test
    fun `空批次不开事务也不执行回调`() {
        val fake = FakeDb()

        assertTrue(SettlementTransaction(fake.db).executeBatch(emptyList()) { _, _, _ ->
            error("Empty batches must not invoke callbacks")
        })

        assertTrue(fake.calls.isEmpty())
    }

    private class FakeDb {
        val calls = ArrayList<String>()

        val db: SupportSQLiteDatabase = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            when (method.name) {
                "execSQL" -> {
                    assertEquals("PRAGMA foreign_keys = ON", args!![0])
                    calls += "foreignKeys"
                    null
                }
                "beginTransactionNonExclusive" -> { calls += "begin"; null }
                "setTransactionSuccessful" -> { calls += "success"; null }
                "endTransaction" -> { calls += "end"; null }
                else -> error("Unexpected database call: ${method.name}")
            }
        } as SupportSQLiteDatabase
    }
}
