package cumulo.data

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import java.lang.reflect.Proxy
import cumulo.core.json.JsonError
import cumulo.core.md.MdImporter
import cumulo.core.model.Dimension
import cumulo.core.model.ItemStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportPlanTest {
    @Test
    fun duplicateTitlesPreviewCountsExistingRowsIndividually() {
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            check(method.name == "query")
            val sql = args!![0] as String
            val bind = args.getOrNull(1) as? Array<*>
            val rows = if (sql.contains("SELECT title, id FROM items") &&
                bind?.getOrNull(0) == "task" && bind?.getOrNull(1) == "todo") {
                listOf(listOf("Same", "first"), listOf("Same", "second"))
            } else emptyList()
            var index = -1
            Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, cursorMethod, cursorArgs ->
                when (cursorMethod.name) {
                    "moveToNext" -> { index++; index < rows.size }
                    "getString" -> rows[index][cursorArgs!![0] as Int]
                    "close" -> null
                    else -> error("Unexpected cursor operation: ${cursorMethod.name}")
                }
            } as Cursor
        } as SupportSQLiteDatabase
        val io = MarkdownIo(db, object : AssetDefaults {
            override fun dimensions(): List<Dimension> = emptyList()
            override fun holidays(): List<Triple<String, String, String>> = emptyList()
        })
        val plan = io.prepareSource(
            """{"version":3,"tasks":[{"title":"Same","status":"pending"},{"title":"Same","status":"done"},{"title":"Same","status":"pending"}]}""",
        )
        assertEquals(1, plan.summary.newTasks)
        assertEquals(2, plan.summary.updatedTasks)
        assertEquals(3, plan.parsed.tasks.size)
        assertTrue(plan.summary.problems.any { it.contains("按出现顺序") })
    }

    @Test
    fun previewKeepsItsPayloadAndSummaryAfterSourceCollectionsChange() {
        val fake = EmptyDb()
        val values = linkedMapOf("body" to 3.0)
        val task = MdImporter.ParsedTask(
            title = "Read",
            dueDate = null,
            dueMinute = null,
            dueSecond = null,
            status = ItemStatus.PENDING,
            values = values,
            parentTitle = null,
        )
        val tasks = mutableListOf(task)
        val settings = linkedMapOf("notifications_enabled" to "1")
        val problems = mutableListOf("Review before import")
        val parsed = MdImporter.Parsed(
            dimensions = listOf(MdImporter.ParsedDimension("body", "Body", 0)),
            habits = emptyList(),
            tasks = tasks,
            plans = emptyList(),
            settings = settings,
            problems = problems,
        )
        val expected = parsed.copy(
            tasks = listOf(task.copy(values = values.toMap())),
            settings = settings.toMap(),
            problems = problems.toList(),
        )
        val plan = markdownIo(fake).prepareParsed(parsed)

        values["body"] = 99.0
        values["mind"] = 7.0
        tasks.clear()
        tasks += task.copy(title = "Changed")
        settings["notifications_enabled"] = "0"
        settings["muted"] = "1"
        problems.clear()
        problems += "Changed problem"

        assertEquals(expected, plan.parsed)
        assertEquals(1, plan.summary.newDimensions)
        assertEquals(1, plan.summary.newTasks)
        assertEquals(1, plan.summary.newItems)
        assertEquals(0, plan.summary.updatedItems)
        assertEquals(1, plan.summary.total)
        assertEquals(listOf("Review before import"), plan.summary.problems)
        assertTrue(fake.calls.all { it == "query" })
    }

    @Test
    fun sourceDigestIsStableAndChangesWithTheConfirmedContent() {
        val fake = EmptyDb()
        val io = markdownIo(fake)
        val source = """{"version":3,"tasks":[{"title":"Read","status":"pending"}]}"""

        val first = io.prepareSource(source)
        val repeated = io.prepareSource(source)
        val changed = io.prepareSource(source.replace("Read", "Write"))

        assertEquals(first.contentSha256, repeated.contentSha256)
        assertNotEquals(first.contentSha256, changed.contentSha256)
        assertEquals("Read", first.parsed.tasks.single().title)
        assertEquals("Write", changed.parsed.tasks.single().title)
        assertTrue(fake.calls.all { it == "query" })
    }

    @Test
    fun invalidJsonFailsBeforeAnyDatabaseOperation() {
        val fake = EmptyDb()

        assertThrows(JsonError::class.java) {
            markdownIo(fake).prepareSource("""{"version":3,"tasks":[}""")
        }

        assertTrue(fake.calls.isEmpty())
    }

    private fun markdownIo(fake: EmptyDb) = MarkdownIo(fake.db, object : AssetDefaults {
        override fun dimensions(): List<Dimension> = emptyList()
        override fun holidays(): List<Triple<String, String, String>> = emptyList()
    })

    private class EmptyDb {
        val calls = ArrayList<String>()
        val db: SupportSQLiteDatabase = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, _ ->
            calls += method.name
            when (method.name) {
                "query" -> emptyCursor()
                else -> error("Unexpected database operation: ${method.name}")
            }
        } as SupportSQLiteDatabase

        private fun emptyCursor(): Cursor = Proxy.newProxyInstance(
            Cursor::class.java.classLoader,
            arrayOf(Cursor::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "moveToNext", "moveToFirst" -> false
                "close" -> null
                else -> error("Unexpected cursor operation: ${method.name}")
            }
        } as Cursor
    }
}
