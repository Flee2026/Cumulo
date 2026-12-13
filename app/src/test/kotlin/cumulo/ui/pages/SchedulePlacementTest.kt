package cumulo.ui.pages

import android.content.ContextWrapper
import cumulo.core.command.DeleteItem
import cumulo.core.command.RestoreItem
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.Occurrence
import cumulo.core.model.OccurrenceStatus
import cumulo.core.model.Schedule
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.RepeatSpec
import cumulo.core.scheduling.Reconcile
import cumulo.core.scheduling.ReconcileAction
import cumulo.core.scheduling.ReconcileInput
import cumulo.core.scheduling.ReconcileMode
import cumulo.core.time.LocalDateResolver
import cumulo.data.AssetDefaults
import cumulo.data.BehaviorSinkImpl
import cumulo.data.MarkdownIo
import cumulo.data.alarm.SqlReconcileGateway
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

class SchedulePlacementTest {
    private val date = LocalDate.of(2026, 11, 6)
    private val zone = "Asia/Tokyo"
    private fun item(id: String = "task", subtype: TaskSubtype = TaskSubtype.TODO) = Item(
        id = id, kind = ItemKind.TASK, taskSubtype = subtype, title = id,
        createdAt = 1L, updatedAt = 1L,
    )

    @Test fun `undated todo placement writes date and time and remains visible in real timeline query`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val items = ItemsRepository(store.db)
            val task = item().copy(status = ItemStatus.DONE)
            items.upsert(task)
            assertEquals(listOf(task.id), items.todos(date.toString()).map { it.id })
            assertTrue(items.timelineOf(date.toString()).isEmpty())

            store.sink().record(requireNotNull(placementCommand(ItemRow(task, emptyMap()), date, 1435, 2L)))

            val placed = items.timelineOf(date.toString()).single()
            assertEquals(task.id, placed.id)
            assertEquals(date.toString(), placed.dueDate)
            assertEquals(1435, placed.dueMinute)
            assertEquals(0, placed.dueSecond)
            assertEquals(ItemStatus.DONE, placed.status)
            assertTrue(items.todos(date.toString()).isEmpty())
            assertTrue(items.timelineOf(date.plusDays(1).toString()).isEmpty())
            assertEquals(setOf(date.toString()), items.taskDatesIn(date.toString(), date.toString()))
            assertEquals(1, store.commits)
        }
    }

    @Test fun `original actual minute does not write or discard existing seconds`() {
        SqliteScheduleDb().use { store ->
            val items = ItemsRepository(store.db)
            items.upsert(item().copy(dueDate = date.toString(), dueMinute = 600, dueSecond = 42))
            val original = requireNotNull(items.byId("task"))

            assertNull(placementCommand(ItemRow(original, emptyMap()), date, 600, 2L))

            assertEquals(original, items.byId("task"))
            assertEquals(0, store.commits)
        }
    }

    @Test fun `moving a non-grid minute to a five minute target writes and clears seconds`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val items = ItemsRepository(store.db)
            items.upsert(item().copy(dueDate = date.toString(), dueMinute = 603, dueSecond = 42))
            val original = requireNotNull(items.byId("task"))

            store.sink().record(requireNotNull(placementCommand(ItemRow(original, emptyMap()), date, 600, 2L)))

            val placed = items.timelineOf(date.toString()).single()
            assertEquals(600, placed.dueMinute)
            assertEquals(0, placed.dueSecond)
            assertEquals(1, store.commits)
        }
    }

    @Test fun `habit placement resolves local time across New York DST transitions`() = runBlocking {
        val timeZone = "America/New_York"
        for (transitionDate in listOf(LocalDate.of(2026, 3, 8), LocalDate.of(2026, 11, 1))) {
            SqliteScheduleDb().use { store ->
                val habit = store.seedHabit(transitionDate, timeZone)
                val occurrences = OccurrencesRepository(store.db)
                val sibling = occurrences.byId("tomorrow")
                val schedule = SchedulesRepository(store.db).byId("schedule")
                val row = ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42)

                store.sink().record(requireNotNull(placementCommand(row, transitionDate, 600, 2L)))

                val placed = requireNotNull(occurrences.byId("today"))
                val expected = transitionDate.atTime(10, 0).atZone(ZoneId.of(timeZone))
                assertEquals(expected.toInstant().toEpochMilli(), placed.dueAtUtc)
                assertEquals(transitionDate.toString(), placed.localDate)
                assertEquals(600, placed.localMinute)
                assertEquals(expected.toLocalDateTime(), LocalDateResolver.atZone(placed.dueAtUtc, timeZone).toLocalDateTime())
                assertEquals(sibling, occurrences.byId("tomorrow"))
                assertEquals(schedule, SchedulesRepository(store.db).byId("schedule"))
                assertEquals(habit, ItemsRepository(store.db).byId(habit.id))
                assertEquals(1, store.commits)
            }
        }
    }

    @Test fun `habit placement into a nonexistent DST time fails without writing`() = runBlocking {
        val transitionDate = LocalDate.of(2026, 3, 8)
        val timeZone = "America/New_York"
        SqliteScheduleDb().use { store ->
            val habit = store.seedHabit(transitionDate, timeZone)
            val occurrences = OccurrencesRepository(store.db)
            val before = occurrences.onDate(transitionDate.toString())
            val row = ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42)
            val command = requireNotNull(placementCommand(row, transitionDate, 150, 2L))

            val failure = runCatching { store.sink().record(command) }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
            assertEquals(before, occurrences.onDate(transitionDate.toString()))
            assertEquals(0, store.commits)
        }
    }

    @Test fun `habit placement moves only current occurrence and clears its seconds`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val habit = store.seedHabit()
            val occurrences = OccurrencesRepository(store.db)
            val schedules = SchedulesRepository(store.db)
            val originalSchedule = schedules.byId("schedule")
            val sibling = occurrences.byId("tomorrow")
            val row = ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42)

            store.sink().record(requireNotNull(placementCommand(row, date, 0, 2L)))

            val moved = requireNotNull(occurrences.byId("today"))
            assertEquals(date.toString(), moved.localDate)
            assertEquals(0, moved.localMinute)
            assertEquals(LocalDateResolver.startOfDayUtcMs(date, zone), moved.dueAtUtc)
            assertEquals(0, occurrenceSecondAt(moved.dueAtUtc, zone))
            assertEquals(sibling, occurrences.byId("tomorrow"))
            assertEquals(originalSchedule, schedules.byId("schedule"))
            assertEquals(habit, ItemsRepository(store.db).byId(habit.id))
            assertEquals(1, store.commits)
        }
    }

    @Test fun `moved habit uses occurrence time for same slot and can move back to seed time`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val seedHabit = store.seedHabit().copy(dueMinute = 540, dueSecond = 42)
            val items = ItemsRepository(store.db)
            items.upsert(seedHabit)
            val habit = requireNotNull(items.byId(seedHabit.id))
            val occurrences = OccurrencesRepository(store.db)
            val schedules = SchedulesRepository(store.db)
            val originalSchedule = schedules.byId("schedule")
            val sibling = occurrences.byId("tomorrow")
            val seed = ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42)

            store.sink().record(requireNotNull(placementCommand(seed, date, 600, 2L)))
            val moved = requireNotNull(occurrences.byId("today"))
            val movedRow = seed.copy(occurrenceMinute = moved.localMinute, occurrenceSecond = 0)
            assertEquals("10:00", movedRow.timeLabel)
            assertEquals(600, movedRow.minuteOfDay)
            assertNull(placementCommand(movedRow, date, 600, 3L))
            assertEquals(DropPlan.NoOp, planDrop(DragSession(movedRow, date, 0f, targetSlot = 120, moved = true)))
            assertEquals(1, store.commits)

            val back = planDrop(DragSession(movedRow, date, 0f, targetSlot = 108, moved = true)) as DropPlan.Place
            store.sink().record(requireNotNull(placementCommand(back.row, back.date, back.minute, 4L)))
            val returned = requireNotNull(occurrences.byId("today"))
            assertEquals(540, returned.localMinute)
            assertEquals(LocalDateResolver.startOfDayUtcMs(date, zone) + 540 * 60_000L, returned.dueAtUtc)
            assertEquals(sibling, occurrences.byId("tomorrow"))
            assertEquals(originalSchedule, schedules.byId("schedule"))
            assertEquals(habit, ItemsRepository(store.db).byId(habit.id))
            assertEquals(2, store.commits)
        }
    }

    @Test fun `moving habit then reconciling keeps one occurrence and reminds at moved time`() = runBlocking {
        for (minute in listOf(535, 545)) {
            SqliteScheduleDb().use { store ->
                val habit = store.seedHabit()
                val occurrences = OccurrencesRepository(store.db)
                val gateway = SqlReconcileGateway(ContextWrapper(null), store.db)
                val schedule = SchedulesRepository(store.db).byId("schedule")
                val tomorrow = occurrences.byId("tomorrow")
                val before = date.atTime(8, 0).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
                assertTrue(gateway.commit(Reconcile.plan(gateway.input(before)).actions))

                store.sink().record(requireNotNull(placementCommand(
                    ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42), date, minute,
                )))

                val moved = requireNotNull(occurrences.byId("today"))
                val plan = Reconcile.plan(gateway.input(before))
                val reminder = plan.actions.filterIsInstance<ReconcileAction.Register>().single()
                assertEquals("today", reminder.occurrenceId)
                assertEquals(moved.dueAtUtc, reminder.atMs)
                assertTrue(plan.actions.any { it is ReconcileAction.Cancel })
                assertTrue(gateway.commit(plan.actions))
                assertEquals(listOf(moved), occurrences.onDate(date.toString()))
                assertEquals(tomorrow, occurrences.byId("tomorrow"))
                assertEquals(schedule, SchedulesRepository(store.db).byId("schedule"))
                assertTrue(Reconcile.plan(gateway.input(before)).isNoop())
                for (mode in listOf(ReconcileMode.COLD, ReconcileMode.REOPEN)) {
                    val rebuilt = Reconcile.plan(gateway.input(before, mode))
                    assertEquals(moved.dueAtUtc, rebuilt.actions.filterIsInstance<ReconcileAction.Register>().single().atMs)
                    assertTrue(gateway.commit(rebuilt.actions))
                    assertEquals(listOf(moved), occurrences.onDate(date.toString()))
                }

                if (minute > 540) {
                    val afterOriginal = date.atTime(9, 1).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
                    val afterOriginalPlan = Reconcile.plan(gateway.input(afterOriginal).copy(leases = emptyList()))
                    assertEquals(moved.dueAtUtc, afterOriginalPlan.actions.filterIsInstance<ReconcileAction.Register>().single().atMs)
                }
            }
        }
    }

    @Test fun `moved earlier or completed habit cannot regenerate original time and next day still materializes`() = runBlocking {
        for (completed in listOf(false, true)) {
            SqliteScheduleDb().use { store ->
                val habit = store.seedHabit()
                val occurrences = OccurrencesRepository(store.db)
                // This fixture leaves the next rule day ungenerated, like a fresh habit.
                store.db.delete("occurrences", "id = ?", arrayOf("tomorrow"))
                store.sink().record(requireNotNull(placementCommand(
                    ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42), date, 535,
                )))
                if (completed) occurrences.setStatus("today", OccurrenceStatus.DONE)
                val today = occurrences.byId("today")
                val gateway = SqlReconcileGateway(ContextWrapper(null), store.db)
                val now = date.atTime(if (completed) 8 else 9, 0).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()

                val plan = Reconcile.plan(gateway.input(now))
                val next = plan.actions.filterIsInstance<ReconcileAction.Register>().single()
                assertEquals(date.plusDays(1).atTime(9, 0, 42).atZone(ZoneId.of(zone)).toInstant().toEpochMilli(), next.atMs)
                assertTrue(gateway.commit(plan.actions))
                assertEquals(listOf(today), occurrences.onDate(date.toString()))
                assertEquals(1, occurrences.onDate(date.plusDays(1).toString()).size)
                assertTrue(Reconcile.plan(gateway.input(now)).isNoop())
            }
        }
    }

    @Test fun `soft deleted habit hides from schedule and restoring preserves occurrence history`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val habit = store.seedHabit()
            val items = ItemsRepository(store.db)
            val occurrences = OccurrencesRepository(store.db)
            val schedules = SchedulesRepository(store.db)
            val history = occurrences.onDate(date.toString())
            fun rows(): List<ItemRow> {
                val scheduleItems = schedules.itemIdsOf(history.map { it.scheduleId })
                val parents = items.itemsByIds(scheduleItems.values)
                return buildScheduleItemRows(
                    emptyList(), occurrences.onDate(date.toString()),
                    scheduleItems.mapNotNull { (scheduleId, itemId) -> parents[itemId]?.let { scheduleId to it } }.toMap(),
                    emptyMap(),
                ) { occurrenceSecondAt(it.dueAtUtc, zone) }
            }
            assertEquals(listOf("today"), rows().map { it.occurrenceId })

            store.sink().record(DeleteItem(habit.id))

            assertTrue(items.habits().isEmpty())
            assertTrue(rows().isEmpty())
            assertEquals(history, occurrences.onDate(date.toString()))
            assertEquals(listOf(habit.id), items.trashRoots().map { it.id })

            store.sink().record(RestoreItem(habit.id))

            assertEquals(listOf(habit.id), items.habits().map { it.id })
            assertEquals(history, occurrences.onDate(date.toString()))
            assertEquals(listOf("today"), rows().map { it.occurrenceId })
            assertEquals("09:00:42", rows().single().timeLabel)
        }
    }

    @Test fun `cross day snooze keeps occurrence date and next daily repeat follows delivery`() {
        SqliteScheduleDb().use { store ->
            store.seedHabit()
            // Exercise materialization with the real schedule#ordinal identity used in alarms.
            store.db.delete("occurrences", "id = ?", arrayOf("tomorrow"))
            val id = "schedule#0"
            store.db.execSQL("UPDATE occurrences SET id = ? WHERE id = ?", arrayOf(id, "today"))
            val occurrences = OccurrencesRepository(store.db)
            val original = requireNotNull(occurrences.byId(id))
            val snoozeAt = date.plusDays(1).atTime(0, 5).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
            occurrences.snooze(id, snoozeAt)
            val snoozed = original.copy(snoozeUntilUtc = snoozeAt)
            val gateway = SqlReconcileGateway(ContextWrapper(null), store.db)
            val before = date.atTime(23, 59).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()

            val plan = Reconcile.plan(gateway.input(before))
            val reminder = plan.actions.filterIsInstance<ReconcileAction.Register>().single()
            assertEquals(id, reminder.occurrenceId)
            assertEquals(snoozeAt, reminder.atMs)
            assertTrue(gateway.commit(plan.actions))
            assertEquals(snoozed, occurrences.byId(id))
            assertEquals(listOf(snoozed), occurrences.onDate(date.toString()))
            assertTrue(occurrences.onDate(date.plusDays(1).toString()).isEmpty())
            assertTrue(Reconcile.plan(gateway.input(before)).isNoop())

            occurrences.markLeaseFired(id)
            val after = snoozeAt + 1L
            val next = Reconcile.plan(gateway.input(after))
            val nextReminder = next.actions.filterIsInstance<ReconcileAction.Register>().single()
            val nextAt = date.plusDays(1).atTime(9, 0, 42).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
            assertEquals("schedule#1", nextReminder.occurrenceId)
            assertEquals(nextAt, nextReminder.atMs)
            assertTrue(gateway.commit(next.actions))
            assertEquals(snoozed, occurrences.byId(id))
            assertEquals(listOf(id), occurrences.onDate(date.toString()).map { it.id })
            assertEquals(listOf("schedule#1"), occurrences.onDate(date.plusDays(1).toString()).map { it.id })
            assertTrue(Reconcile.plan(gateway.input(after)).isNoop())
        }
    }

    private fun SqlReconcileGateway.input(now: Long, mode: ReconcileMode = ReconcileMode.WARM) = ReconcileInput(
        schedules = loadSchedules(), leases = loadLeases(), nowUtcMs = now, mode = mode,
        ordinalBase = ::ordinalBaseOf, occurrenceAt = ::occurrenceAt, occurrenceOnDate = ::occurrenceOnDate,
        snoozes = loadSnoozes(),
    )

    @Test fun `failure after item update rolls back scheduling and dimension values`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val items = ItemsRepository(store.db)
            val task = item()
            items.upsert(task)
            store.db.execSQL("INSERT INTO dimensions (key, name, sort_order) VALUES ('body','体质',0)")
            items.putDimensionValues(task.id, mapOf("body" to 3.0))
            val original = items.byId(task.id)
            val command = requireNotNull(placementCommand(
                ItemRow(task, mapOf("missing_dimension" to 8.0)), date, 600, 2L,
            ))

            val failure = runCatching { store.sink().record(command) }.exceptionOrNull()

            assertTrue(failure?.message.orEmpty().contains("FOREIGN KEY constraint failed"))
            assertEquals(original, items.byId(task.id))
            assertEquals(mapOf("body" to 3.0), items.dimensionValues(task.id))
            assertEquals(listOf(task.id), items.todos(date.toString()).map { it.id })
            assertTrue(items.timelineOf(date.toString()).isEmpty())
            assertEquals(0, store.commits)
        }
    }

    @Test fun `failed occurrence update propagates and leaves habit and occurrence unchanged`() = runBlocking {
        SqliteScheduleDb().use { store ->
            val habit = store.seedHabit()
            val occurrences = OccurrencesRepository(store.db)
            val before = occurrences.onDate(date.toString())
            val schedule = SchedulesRepository(store.db).byId("schedule")
            store.db.execSQL("""
                CREATE TRIGGER fail_drop AFTER UPDATE OF due_at_utc ON occurrences
                BEGIN SELECT RAISE(ABORT, 'drop write failed'); END
            """.trimIndent())
            val command = requireNotNull(placementCommand(
                ItemRow(habit, emptyMap(), "today", 540, occurrenceSecond = 42), date, 600, 2L,
            ))

            val failure = runCatching { store.sink().record(command) }.exceptionOrNull()

            assertTrue(failure?.message.orEmpty().contains("drop write failed"))
            assertEquals(before, occurrences.onDate(date.toString()))
            assertEquals(schedule, SchedulesRepository(store.db).byId("schedule"))
            assertEquals(habit, ItemsRepository(store.db).byId(habit.id))
            assertEquals(0, store.commits)
        }
    }

    private fun SqliteScheduleDb.seedHabit(onDate: LocalDate = date, timeZone: String = zone): Item {
        val habit = item("habit", TaskSubtype.HABIT)
        ItemsRepository(db).upsert(habit)
        SchedulesRepository(db).upsert(Schedule(
            id = "schedule", itemId = habit.id, startLocal = "${onDate}T09:00:42",
            anchorTz = timeZone, repeat = RepeatSpec(days = 1),
        ))
        val occurrences = OccurrencesRepository(db)
        for ((index, id) in listOf("today", "tomorrow").withIndex()) {
            val occurrenceDate = onDate.plusDays(index.toLong())
            occurrences.upsert(Occurrence(
                id = id, scheduleId = "schedule", ordinal = index,
                dueAtUtc = occurrenceDate.atTime(9, 0, 42).atZone(ZoneId.of(timeZone)).toInstant().toEpochMilli(),
                localDate = occurrenceDate.toString(), localMinute = 540, status = OccurrenceStatus.PENDING,
            ))
        }
        return habit
    }

    private fun SqliteScheduleDb.sink() = BehaviorSinkImpl(db, MarkdownIo(db, object : AssetDefaults {
        override fun dimensions() = emptyList<cumulo.core.model.Dimension>()
        override fun holidays() = emptyList<Triple<String, String, String>>()
    }))
}
