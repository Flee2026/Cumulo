package cumulo.ui.pages

import android.content.ContextWrapper
import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.command.ImportMarkdown
import cumulo.core.md.JsonTransfer
import cumulo.core.md.MdExporter
import cumulo.core.md.MdSnapshot
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.Occurrence
import cumulo.core.model.OccurrenceStatus
import cumulo.core.model.Schedule
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.Reconcile
import cumulo.core.scheduling.ReconcileAction
import cumulo.core.scheduling.ReconcileInput
import cumulo.core.scheduling.ReconcileMode
import cumulo.core.scheduling.RepeatSpec
import cumulo.core.transaction.TxStep
import cumulo.data.AssetDefaults
import cumulo.data.ImportPlan
import cumulo.data.MarkdownIo
import cumulo.data.SettlementTransaction
import cumulo.data.alarm.SqlReconcileGateway
import cumulo.data.repo.ItemsRepository
import cumulo.data.repo.OccurrencesRepository
import cumulo.data.repo.SchedulesRepository
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercise the production import writer and subsequent reconcile against real SQLite. */
class ImportHabitScheduleTest {
    private val date = LocalDate.of(2026, 11, 6)
    private val zone = ZoneId.of("Asia/Tokyo")
    private val occurrenceIds = (0..5).map { "schedule-old#$it" }

    @Test fun `JSON habit time overwrite updates pending instances and subsequent alarms`() =
        assertTimeOverwrite { JsonTransfer.export(it, "now") }

    @Test fun `Markdown habit time overwrite updates pending instances and subsequent alarms`() =
        assertTimeOverwrite { MdExporter.document(it, "now") }

    private fun assertTimeOverwrite(export: (MdSnapshot) -> String) {
        val cases = listOf(
            date to zone,
            LocalDate.of(2026, 3, 8) to ZoneId.of("America/New_York"),
            LocalDate.of(2026, 11, 1) to ZoneId.of("America/New_York"),
        )
        for ((today, anchorZone) in cases) SqliteScheduleDb().use { store ->
            store.seedHabit(today, anchorZone)
            val occurrences = OccurrencesRepository(store.db)
            val schedules = SchedulesRepository(store.db)
            val io = store.io()
            val terminal = occurrenceIds.take(3).associateWith(occurrences::byId)
            val gateway = SqlReconcileGateway(ContextWrapper(null), store.db)
            val now = today.atTime(8, 0).atZone(anchorZone).toInstant().toEpochMilli()
            assertTrue(gateway.commit(Reconcile.plan(gateway.input(now)).actions))
            val importedRepeat = RepeatSpec(
                days = 1, months = 2, years = 1,
                weekdays = setOf(DayOfWeek.MONDAY), monthDays = setOf(15), yearMonths = setOf(3, 11),
            )
            val snapshot = io.snapshot().let { snapshot ->
                snapshot.copy(
                    habits = snapshot.habits.map { it.copy(dueMinute = 615, dueSecond = 37) },
                    schedules = mapOf("habit" to importedRepeat),
                )
            }
            val plan = io.prepareSource(export(snapshot))
            assertEquals(1, plan.summary.updatedHabits)
            assertEquals(0, plan.summary.newHabits)
            val commitsBefore = store.commits

            store.apply(io, plan)

            assertEquals(commitsBefore + 1, store.commits)
            val schedule = requireNotNull(schedules.byItem("habit"))
            assertEquals("schedule-old", schedule.id)
            assertEquals(anchorZone.id, schedule.anchorTz)
            assertEquals("${today.minusDays(3)}T10:15:37", schedule.startLocal)
            assertEquals(importedRepeat, schedule.repeat)
            assertEquals(terminal, occurrenceIds.take(3).associateWith(occurrences::byId))
            for ((offset, id) in occurrenceIds.drop(3).withIndex()) {
                val occurrence = requireNotNull(occurrences.byId(id))
                val expectedDate = today.plusDays(offset.toLong())
                val expectedTime = expectedDate.atTime(10, 15, 37).atZone(anchorZone)
                assertEquals(expectedDate.toString(), occurrence.localDate)
                assertEquals(615, occurrence.localMinute)
                assertEquals(expectedTime.toInstant().toEpochMilli(), occurrence.dueAtUtc)
                assertEquals(OccurrenceStatus.PENDING, occurrence.status)
            }
            val changed = Reconcile.plan(gateway.input(now))
            val reminder = changed.actions.filterIsInstance<ReconcileAction.Register>().single()
            assertEquals("schedule-old#3", reminder.occurrenceId)
            assertEquals(today.atTime(10, 15, 37).atZone(anchorZone).toInstant().toEpochMilli(), reminder.atMs)
            assertTrue(changed.actions.any { it is ReconcileAction.Cancel })
            assertTrue(gateway.commit(changed.actions))
            assertEquals(listOf("schedule-old#3"), occurrences.onDate(today.toString()).map { it.id })
            assertTrue(Reconcile.plan(gateway.input(now)).isNoop())
            for (mode in listOf(ReconcileMode.COLD, ReconcileMode.REOPEN)) {
                val rebuilt = Reconcile.plan(gateway.input(now, mode))
                assertEquals(reminder, rebuilt.actions.filterIsInstance<ReconcileAction.Register>().single())
                assertTrue(gateway.commit(rebuilt.actions))
            }
            assertEquals(terminal, occurrenceIds.take(3).associateWith(occurrences::byId))
            assertEquals(6, occurrenceIds.count { occurrences.byId(it) != null })
        }
    }

    @Test fun `import without explicit habit time preserves occurrence times and rule anchor`() {
        SqliteScheduleDb().use { store ->
            store.seedHabit()
            val io = store.io()
            val occurrences = OccurrencesRepository(store.db)
            val before = occurrenceIds.associateWith(occurrences::byId)
            val old = requireNotNull(SchedulesRepository(store.db).byItem("habit"))
            val snapshot = io.snapshot().let { snapshot ->
                snapshot.copy(habits = snapshot.habits.map { it.copy(dueMinute = null, dueSecond = null) })
            }

            store.apply(io, io.prepareSource(JsonTransfer.export(snapshot, "now")))

            val schedule = requireNotNull(SchedulesRepository(store.db).byItem("habit"))
            assertEquals(old.startLocal, schedule.startLocal)
            assertEquals(old.repeat, schedule.repeat)
            assertEquals(before, occurrenceIds.associateWith(occurrences::byId))
        }
    }

    @Test fun `failed pending occurrence update rolls back the entire import`() {
        SqliteScheduleDb().use { store ->
            store.seedHabit()
            val io = store.io()
            val occurrences = OccurrencesRepository(store.db)
            val before = occurrenceIds.associateWith(occurrences::byId)
            val item = ItemsRepository(store.db).byId("habit")
            val schedule = SchedulesRepository(store.db).byItem("habit")
            val snapshot = io.snapshot().let { snapshot ->
                snapshot.copy(habits = snapshot.habits.map { it.copy(dueMinute = 615, dueSecond = 37) })
            }
            val plan = io.prepareSource(JsonTransfer.export(snapshot, "now"))
            store.db.execSQL("""
                CREATE TRIGGER reject_import_time BEFORE UPDATE OF due_at_utc ON occurrences
                WHEN OLD.id = 'schedule-old#4'
                BEGIN SELECT RAISE(ABORT, 'import time failed'); END
            """.trimIndent())

            val failure = runCatching { store.apply(io, plan) }.exceptionOrNull()

            assertNotNull(failure)
            assertEquals(0, store.commits)
            assertEquals(before, occurrenceIds.associateWith(occurrences::byId))
            assertEquals(item, ItemsRepository(store.db).byId("habit"))
            assertEquals(schedule, SchedulesRepository(store.db).byItem("habit"))
        }
    }

    private fun SqliteScheduleDb.seedHabit(today: LocalDate = date, anchorZone: ZoneId = zone) {
        ItemsRepository(db).upsert(Item(
            id = "habit", kind = ItemKind.TASK, taskSubtype = TaskSubtype.HABIT, title = "晨间习惯",
            createdAt = 1L, updatedAt = 1L, dueMinute = 540, dueSecond = 42,
        ))
        SchedulesRepository(db).upsert(Schedule(
            id = "schedule-old", itemId = "habit", startLocal = "${today.minusDays(3)}T09:00:42",
            anchorTz = anchorZone.id, repeat = RepeatSpec.daily(),
        ))
        val statuses = listOf(
            OccurrenceStatus.DONE, OccurrenceStatus.DISMISSED, OccurrenceStatus.MISSED,
            OccurrenceStatus.PENDING, OccurrenceStatus.PENDING, OccurrenceStatus.PENDING,
        )
        for ((ordinal, id) in occurrenceIds.withIndex()) {
            val occurrenceDate = today.plusDays(ordinal - 3L)
            OccurrencesRepository(db).upsert(Occurrence(
                id = id, scheduleId = "schedule-old", ordinal = ordinal,
                dueAtUtc = occurrenceDate.atTime(9, 0, 42).atZone(anchorZone).toInstant().toEpochMilli(),
                localDate = if (ordinal == 5) "" else occurrenceDate.toString(),
                localMinute = 540, status = statuses[ordinal],
            ))
        }
    }

    private fun SqlReconcileGateway.input(now: Long, mode: ReconcileMode = ReconcileMode.WARM) = ReconcileInput(
        schedules = loadSchedules(), leases = loadLeases(), nowUtcMs = now, mode = mode,
        ordinalBase = ::ordinalBaseOf, occurrenceAt = ::occurrenceAt, occurrenceOnDate = ::occurrenceOnDate,
        snoozes = loadSnoozes(),
    )

    private fun SqliteScheduleDb.io() = MarkdownIo(db, object : AssetDefaults {
        override fun dimensions() = emptyList<cumulo.core.model.Dimension>()
        override fun holidays() = emptyList<Triple<String, String, String>>()
    })

    private fun SqliteScheduleDb.apply(io: MarkdownIo, plan: ImportPlan) {
        // Match importFrom's production writer and transaction without filesystem backup IO.
        val apply = MarkdownIo::class.java.getDeclaredMethod(
            "applyImport", SupportSQLiteDatabase::class.java, ImportPlan::class.java,
        ).apply { isAccessible = true }
        assertTrue(SettlementTransaction(db).execute(ImportMarkdown(
            fileCount = 1, itemCount = plan.summary.total, eventCount = 0,
            dimensionCount = plan.summary.newDimensions + plan.summary.updatedDimensions,
        )) { step -> if (step == TxStep.WRITE_EVENT) apply.invoke(io, db, plan) })
    }
}
