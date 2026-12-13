package cumulo.ui.pages

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.command.ImportMarkdown
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import cumulo.core.transaction.TxStep
import cumulo.data.AssetDefaults
import cumulo.data.ImportPlan
import cumulo.data.MarkdownIo
import cumulo.data.SettlementTransaction
import cumulo.data.repo.ItemsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The transport uses real SQLite, the published migrations, and the production import writer. */
class ImportRoundTripTest {
    @Test fun `JSON duplicate task round trip preserves IDs after manual sorting`() =
        assertTaskRoundTrip { it.exportJson("2026-11-06T12:00") }

    @Test fun `Markdown duplicate task round trip preserves IDs after manual sorting`() =
        assertTaskRoundTrip { it.exportMarkdown("2026-11-06T12:00") }

    private fun assertTaskRoundTrip(export: (MarkdownIo) -> String) {
        SqliteScheduleDb().use { store ->
            val repo = ItemsRepository(store.db)
            // Insertion, creation, and current manual order deliberately differ. The final two
            // share all ordering keys, exercising the stable SQLite rowid tie-break as well.
            repo.upsert(task("first", 100, 3, 500).copy(status = ItemStatus.DONE, dueSecond = 42))
            repo.upsert(task("second", 200, 2, 600))
            repo.upsert(task("third", 200, 2, 700))
            store.db.execSQL("UPDATE items SET sort_order = 4 WHERE id = 'first'")
            val io = store.io()
            assertEquals(listOf("second", "third", "first"), repo.importRows("task", "todo").map { it.second })
            val before = taskPayloads(repo)
            val source = export(io)

            repeat(2) {
                val plan = io.prepareSource(source)
                assertEquals(0, plan.summary.newTasks)
                assertEquals(3, plan.summary.updatedTasks)
                store.apply(io, plan)
                assertEquals(before, taskPayloads(repo))
                assertEquals(source, export(io))
            }
            assertEquals(2, store.commits)
        }
    }

    @Test fun `duplicate habits and plans match export creation order rather than insertion order`() {
        SqliteScheduleDb().use { store ->
            val repo = ItemsRepository(store.db)
            repo.upsert(task("habit-late", 200, 0, 500).copy(taskSubtype = TaskSubtype.HABIT, dueDate = null))
            repo.upsert(task("habit-early", 100, 0, 600).copy(
                taskSubtype = TaskSubtype.HABIT, dueDate = null, status = ItemStatus.DONE,
            ))
            repo.upsert(plan("plan-late", 200, "late"))
            repo.upsert(plan("plan-early", 100, "early").copy(status = ItemStatus.DONE))
            val io = store.io()
            val habits = listOf("habit-early", "habit-late")
            val plans = listOf("plan-early", "plan-late")
            assertEquals(habits, repo.importRows("task", "habit").map { it.second })
            assertEquals(plans, repo.importRows("plan", null).map { it.second })
            val before = taskPayloads(repo)
            for (source in listOf(io.exportJson("now"), io.exportMarkdown("now"))) {
                val prepared = io.prepareSource(source)
                assertEquals(0, prepared.summary.newItems)
                assertEquals(2, prepared.summary.updatedHabits)
                assertEquals(2, prepared.summary.updatedPlans)
                store.apply(io, prepared)
                assertEquals(before, taskPayloads(repo))
            }
        }
    }

    @Test fun `excess duplicate rows are added once and preview agrees with repeated import`() {
        SqliteScheduleDb().use { source ->
            val sourceRepo = ItemsRepository(source.db)
            for (index in 1..3) sourceRepo.upsert(task("source-$index", index.toLong(), index, index * 100))
            val json = source.io().exportJson("now")
            SqliteScheduleDb().use { target ->
                val repo = ItemsRepository(target.db)
                repo.upsert(task("existing", 0, 1, 10))
                val io = target.io()
                val first = io.prepareSource(json)
                assertEquals(2, first.summary.newTasks)
                assertEquals(1, first.summary.updatedTasks)
                target.apply(io, first)
                assertEquals(3, repo.all().size)
                assertEquals(100, repo.byId("existing")?.dueMinute)
                val afterFirst = taskPayloads(repo)

                val second = io.prepareSource(json)
                assertEquals(0, second.summary.newTasks)
                assertEquals(3, second.summary.updatedTasks)
                target.apply(io, second)
                assertEquals(afterFirst, taskPayloads(repo))
                assertEquals(3, repo.all().size)
            }
        }
    }

    private fun task(id: String, created: Long, order: Int, minute: Int) = Item(
        id = id, kind = ItemKind.TASK, taskSubtype = TaskSubtype.TODO, title = "同名条目",
        createdAt = created, updatedAt = created, dueDate = "2026-11-06", dueMinute = minute,
        sortOrder = order,
    )

    private fun plan(id: String, created: Long, table: String) = Item(
        id = id, kind = ItemKind.PLAN, title = "同名计划表", note = table,
        createdAt = created, updatedAt = created,
    )

    private fun taskPayloads(repo: ItemsRepository) = repo.all().associate { item ->
        item.id to listOf(item.title, item.note, item.status, item.taskSubtype,
            item.dueDate, item.dueMinute, item.dueSecond, item.sortOrder, item.createdAt)
    }

    private fun SqliteScheduleDb.io() = MarkdownIo(db, object : AssetDefaults {
        override fun dimensions() = emptyList<cumulo.core.model.Dimension>()
        override fun holidays() = emptyList<Triple<String, String, String>>()
    })

    private fun SqliteScheduleDb.apply(io: MarkdownIo, plan: ImportPlan) {
        // Context/backup IO is outside this database regression. Invoke the exact private writer
        // used by importFrom, under the same command and transaction, without widening its API.
        val apply = MarkdownIo::class.java.getDeclaredMethod(
            "applyImport", SupportSQLiteDatabase::class.java, ImportPlan::class.java,
        ).apply { isAccessible = true }
        assertTrue(SettlementTransaction(db).execute(ImportMarkdown(
            fileCount = 1, itemCount = plan.summary.total, eventCount = 0,
            dimensionCount = plan.summary.newDimensions + plan.summary.updatedDimensions,
        )) { step -> if (step == TxStep.WRITE_EVENT) apply.invoke(io, db, plan) })
    }
}
