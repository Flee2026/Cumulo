package cumulo.core.notification

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId

class ReminderDeliveryTest {
    @Test
    fun `default series includes first alert and stops after six successes`() {
        val start = 100_000L
        val request = reminder("task-a", start)
        val store = MemoryStore(listOf(request))
        assertEquals(6, request.totalCount)
        assertEquals(180_000L, request.intervalMs)
        repeat(6) { index ->
            val now = start + index * request.intervalMs
            // A recreated dispatcher reads only persisted per-series progress.
            val next = drain(store, now) { true }
            assertEquals(index + 1, store.posted.size)
            assertEquals(index + 1, store.current.getValue(request.id).request.deliveredCount)
            assertEquals(if (index < 5) now + request.intervalMs else null, next)
        }
        assertNull(drain(store, start + 6 * request.intervalMs) {
            throw AssertionError("a seventh alert is forbidden for this series")
        })
        assertEquals("posted", store.current.getValue(request.id).status)
        assertEquals(6, store.posted.size)
    }

    @Test
    fun `task and habit series do not share six alert quota`() {
        val start = 100_000L
        val task = reminder("task-a", start)
        val habit = reminder("habit-a", start)
        val store = MemoryStore(listOf(task, habit))
        repeat(6) { drain(store, start + it * task.intervalMs) { true } }
        assertEquals(12, store.posted.size)
        assertEquals(6, store.posted.count { it.id == task.id })
        assertEquals(6, store.posted.count { it.id == habit.id })
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `older waiting series does not block another task first alert`() {
        val now = 100_000L
        val waiting = reminder("older", 10_000).copy(nextAttemptAt = now + 60_000)
        val due = reminder("newer", 50_000)
        val store = MemoryStore(listOf(waiting, due))
        val next = drain(store, now) {
            assertEquals(due.id, it.id)
            true
        }
        assertEquals(listOf(MemoryStore.Posted(due.id, now)), store.posted)
        assertEquals(now + 60_000, next)
    }

    @Test
    fun `failed alert does not consume count or block another series`() {
        val now = 100_000L
        val failed = reminder("task-a", 10_000)
        val ready = reminder("task-b", 20_000, ReminderRepeatPolicy(totalCount = 1))
        val store = MemoryStore(listOf(failed, ready))
        val retry = drain(store, now) { it.id != failed.id }
        assertEquals(now + failed.intervalMs, retry)
        assertEquals(0, store.current.getValue(failed.id).request.deliveredCount)
        assertEquals(listOf(MemoryStore.Posted(ready.id, now)), store.posted)
        assertEquals("queued", store.current.getValue(failed.id).status)
        drain(store, retry!!) { true }
        assertEquals(1, store.current.getValue(failed.id).request.deliveredCount)
        assertEquals(2, store.posted.size)
    }

    @Test
    fun `restart waits for exact series boundary and never catches up in bursts`() {
        val start = 100_000L
        val request = reminder("task-a", start)
        val store = MemoryStore(listOf(request))
        val next = drain(store, start) { true }!!
        assertEquals(next, drain(store, next - 1) {
            throw AssertionError("one millisecond early")
        })
        assertEquals(1, store.posted.size)
        assertEquals(next + request.intervalMs, drain(store, next) { true })
        assertEquals(next + request.intervalMs, drain(store, next) {
            throw AssertionError("a duplicate callback must not repeat an alert")
        })
        val resumed = next + 10 * request.intervalMs
        assertEquals(resumed + request.intervalMs, drain(store, resumed) { true })
        assertEquals(3, store.posted.size)
        assertEquals(resumed, store.current.getValue(request.id).request.lastDeliveredAt)
    }

    @Test
    fun `repetition crosses midnight and keeps original and explicitly snoozed times`() {
        val zone = ZoneId.of("America/New_York")
        val originalDay = LocalDate.of(2026, 10, 31)
        val due = originalDay.atTime(23, 55).atZone(zone).toInstant().toEpochMilli()
        val snoozed = originalDay.plusDays(1).atTime(0, 5).atZone(zone).toInstant().toEpochMilli()
        val request = PendingReminder.fromAlarm("habit#1", "habit", "habit#1", due, snoozed, snoozed)
        val store = MemoryStore(listOf(request))
        repeat(6) { drain(store, snoozed + it * request.intervalMs) { true } }
        assertEquals(6, store.posted.size)
        assertEquals(due, store.current.getValue(request.id).request.originalDueAt)
        assertEquals(snoozed, store.current.getValue(request.id).request.scheduledAt)
        val lateStart = originalDay.atTime(23, 59).atZone(zone).toInstant().toEpochMilli()
        val crossing = reminder("task-b", lateStart)
        val crossingStore = MemoryStore(listOf(crossing))
        repeat(6) { drain(crossingStore, lateStart + it * crossing.intervalMs) { true } }
        assertEquals(6, crossingStore.posted.size)
        assertTrue(crossingStore.posted.last().at > originalDay.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
    }

    @Test
    fun `configured count and interval are captured in each new series`() {
        val first = reminder("task-a", 100_000, ReminderRepeatPolicy(totalCount = 2, intervalMinutes = 1))
        val second = reminder("task-b", 100_000, ReminderRepeatPolicy(totalCount = 3, intervalMinutes = 10))
        assertEquals(2, first.totalCount)
        assertEquals(60_000L, first.intervalMs)
        assertEquals(3, second.totalCount)
        assertEquals(600_000L, second.intervalMs)
        val store = MemoryStore(listOf(first))
        assertEquals(160_000L, drain(store, 100_000) { true })
        assertNull(drain(store, 160_000) { true })
        assertEquals(2, store.posted.size)
        assertThrows(IllegalArgumentException::class.java) { ReminderRepeatPolicy(totalCount = 0) }
        assertThrows(IllegalArgumentException::class.java) { ReminderRepeatPolicy(totalCount = 100) }
        assertThrows(IllegalArgumentException::class.java) { ReminderRepeatPolicy(intervalMinutes = 0) }
        assertThrows(IllegalArgumentException::class.java) { ReminderRepeatPolicy(intervalMinutes = 1441) }
    }

    @Test
    fun `started acknowledgement stops series without completing task`() {
        val request = reminder("task-a", 100_000)
        val store = MemoryStore(listOf(request))
        drain(store, 100_000) { true }
        store.finish(request.id, "cancelled", "started")
        assertNull(drain(store, 500_000) {
            throw AssertionError("started series must stay stopped after restart")
        })
        assertEquals(1, store.posted.size)
        assertEquals("cancelled:started", store.finished[request.id])
        assertEquals("task-a", store.current.getValue(request.id).request.itemId)
    }

    @Test
    fun `edit completion or delete invalidates entire remaining series`() {
        for (change in listOf("edit", "complete", "delete")) {
            val request = reminder(change, 100_000)
            val store = MemoryStore(listOf(request))
            drain(store, 100_000) { true }
            var published = false
            val next = ReminderDispatcher(store).drain(500_000, true, true, { false }) {
                published = true
                true
            }
            assertNull(next)
            assertFalse(published)
            assertEquals("cancelled:item_changed", store.finished[request.id])
            assertEquals(1, store.posted.size)
        }
    }

    @Test
    fun `notification and channel switches stop series before publishing`() {
        for ((notifications, channel) in listOf(false to true, true to false)) {
            val request = reminder("task-a", 100_000)
            val store = MemoryStore(listOf(request))
            assertNull(ReminderDispatcher(store).drain(100_000, notifications, channel, { true }) {
                throw AssertionError("disabled alerts must not publish")
            })
            assertTrue(store.posted.isEmpty())
            assertTrue(store.finished.getValue(request.id).startsWith("suppressed:"))
        }
    }

    private fun reminder(key: String, due: Long, policy: ReminderRepeatPolicy = ReminderRepeatPolicy()) =
        PendingReminder.fromAlarm(key, key, if (key.startsWith("habit")) "occ:$key" else null, due, due, due, policy)

    private fun drain(store: MemoryStore, now: Long, publish: (PendingReminder) -> Boolean) =
        ReminderDispatcher(store).drain(now, true, true, { true }, publish)

    private class MemoryStore(requests: List<PendingReminder>) : ReminderDeliveryStore {
        data class Row(var request: PendingReminder, var status: String = "queued")
        data class Posted(val id: String, val at: Long)
        val current = requests.associate { it.id to Row(it) }.toMutableMap()
        val finished = mutableMapOf<String, String>()
        val posted = mutableListOf<Posted>()

        override fun pending() = current.values.filter { it.status == "queued" }.map { it.request }

        override fun finish(id: String, status: String, reason: String?) {
            val row = current.getValue(id)
            if (row.status != "queued") return
            row.status = status
            finished[id] = if (reason == null) status else "$status:$reason"
        }

        override fun defer(id: String, until: Long, reason: String) {
            val row = current.getValue(id)
            if (row.status == "queued") row.request = row.request.copy(nextAttemptAt = until)
        }

        override fun recordSuccess(id: String, deliveredAt: Long) {
            val row = current.getValue(id)
            if (row.status != "queued") return
            val count = row.request.deliveredCount + 1
            row.request = row.request.copy(deliveredCount = count, lastDeliveredAt = deliveredAt,
                nextAttemptAt = deliveredAt + row.request.intervalMs)
            posted += Posted(id, deliveredAt)
            if (count >= row.request.totalCount) row.status = "posted"
        }
    }
}
