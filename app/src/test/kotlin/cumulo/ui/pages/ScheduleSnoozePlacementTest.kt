package cumulo.ui.pages

import cumulo.core.command.RescheduleOccurrence
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.Occurrence
import cumulo.core.model.OccurrenceStatus
import cumulo.core.model.Schedule
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.RepeatSpec
import cumulo.data.AssetDefaults
import cumulo.data.BehaviorSinkImpl
import cumulo.data.MarkdownIo
import cumulo.data.repo.ItemsRepository
import cumulo.data.repo.OccurrencesRepository
import cumulo.data.repo.SchedulesRepository
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleSnoozePlacementTest {
    private val date = LocalDate.of(2026, 11, 9)
    private val zone = ZoneId.of("Asia/Tokyo")

    @Test fun `moving a snoozed occurrence atomically replaces snooze with new due time`() = runBlocking {
        for (minute in listOf(0, 1435)) {
            SqliteScheduleDb().use { store ->
                val row = store.seedSnoozedHabit()
                val occurrences = OccurrencesRepository(store.db)
                val original = requireNotNull(occurrences.byId("today"))
                val sibling = occurrences.byId("tomorrow")
                val schedule = SchedulesRepository(store.db).byId("schedule")
                val habit = ItemsRepository(store.db).byId(row.item.id)

                store.sink().record(requireNotNull(placementCommand(row, date, minute)))

                val moved = requireNotNull(occurrences.byId("today"))
                assertNull(moved.snoozeUntilUtc)
                assertEquals(original.copy(
                    dueAtUtc = date.atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli(),
                    localMinute = minute, snoozeUntilUtc = null,
                ), moved)
                assertEquals(sibling, occurrences.byId("tomorrow"))
                assertEquals(schedule, SchedulesRepository(store.db).byId("schedule"))
                assertEquals(habit, ItemsRepository(store.db).byId(row.item.id))
                assertEquals(1, store.commits)
            }
        }
    }

    @Test fun `cancel no target and original slot preserve snooze and precise seconds without writes`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val row = store.seedSnoozedHabit()
            val occurrences = OccurrencesRepository(store.db)
            val original = occurrences.pendingOf("schedule")
            for (ending in listOf("cancel", "no target", "original slot")) {
                val coordinator = AllDayDragCoordinator()
                coordinator.begin(row, date, 100f)
                coordinator.geometry(0f, 600f, 0f, 144f)
                coordinator.move(44f)
                when (ending) {
                    "cancel" -> { coordinator.target(120); coordinator.cancel() }
                    "no target" -> coordinator.target(null)
                    else -> coordinator.target(108)
                }
                val plan = coordinator.finish()
                if (plan is DropPlan.Place) {
                    placementCommand(plan.row, plan.date, plan.minute)?.let { store.sink().record(it) }
                }

                assertEquals(ending, DropPlan.NoOp, plan)
                assertEquals(ending, original, occurrences.pendingOf("schedule"))
                assertEquals(ending, 0, store.commits)
            }

            assertNull(placementCommand(row, date, 540))
            // A stale/repeated command must also preserve snooze and seconds at the sink boundary.
            store.sink().record(RescheduleOccurrence("today", 540))
            assertEquals(original, occurrences.pendingOf("schedule"))
        }
    }

    @Test fun `failed reschedule rolls back both new time and cleared snooze`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val row = store.seedSnoozedHabit()
            val occurrences = OccurrencesRepository(store.db)
            val original = occurrences.pendingOf("schedule")
            store.db.execSQL("""
                CREATE TRIGGER fail_snoozed_drop AFTER UPDATE OF due_at_utc ON occurrences
                BEGIN SELECT RAISE(ABORT, 'snoozed drop write failed'); END
            """.trimIndent())

            val failure = runCatching {
                store.sink().record(requireNotNull(placementCommand(row, date, 600)))
            }.exceptionOrNull()

            assertTrue(failure?.message.orEmpty().contains("snoozed drop write failed"))
            assertEquals(original, occurrences.pendingOf("schedule"))
            assertEquals(0, store.commits)
        }
    }

    private fun SqliteScheduleDb.seedSnoozedHabit(): ItemRow {
        val habit = Item(
            id = "habit", kind = ItemKind.TASK, taskSubtype = TaskSubtype.HABIT,
            title = "习惯", dueMinute = 540, dueSecond = 42, createdAt = 1L, updatedAt = 1L,
        )
        ItemsRepository(db).upsert(habit)
        SchedulesRepository(db).upsert(Schedule(
            id = "schedule", itemId = habit.id, startLocal = "${date}T09:00:42",
            anchorTz = zone.id, repeat = RepeatSpec(days = 1),
        ))
        for ((index, id) in listOf("today", "tomorrow").withIndex()) {
            val occurrenceDate = date.plusDays(index.toLong())
            OccurrencesRepository(db).upsert(Occurrence(
                id = id, scheduleId = "schedule", ordinal = index,
                dueAtUtc = occurrenceDate.atTime(9, 0, 42).atZone(zone).toInstant().toEpochMilli(),
                localDate = occurrenceDate.toString(), localMinute = 540, status = OccurrenceStatus.PENDING,
                snoozeUntilUtc = occurrenceDate.plusDays(1).atTime(0, 30).atZone(zone).toInstant().toEpochMilli(),
            ))
        }
        return ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42)
    }

    private fun SqliteScheduleDb.sink() = BehaviorSinkImpl(db, MarkdownIo(db, object : AssetDefaults {
        override fun dimensions() = emptyList<cumulo.core.model.Dimension>()
        override fun holidays() = emptyList<Triple<String, String, String>>()
    }))
}
