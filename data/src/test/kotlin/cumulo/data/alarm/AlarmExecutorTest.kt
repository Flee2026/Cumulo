package cumulo.data.alarm

import cumulo.core.scheduling.AlarmKind
import cumulo.core.scheduling.AnchorIds
import cumulo.core.scheduling.ReconcileAction
import cumulo.data.alarm.AlarmExecutor.RegistrationMethod
import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmExecutorTest {
    @Test
    fun exactOneTimeTaskUsesAlarmClock() {
        val action = ReconcileAction.RegisterItem("task", 1000L, AlarmKind.EXACT)

        assertEquals(RegistrationMethod.ALARM_CLOCK, AlarmExecutor.registrationMethod(action))
    }

    @Test
    fun exactScheduledReminderUsesAlarmClock() {
        val action = ReconcileAction.Register("habit", "habit#1", 1000L, AlarmKind.EXACT)

        assertEquals(RegistrationMethod.ALARM_CLOCK, AlarmExecutor.registrationMethod(action))
    }

    @Test
    fun exactSeriesQueueUsesAlarmClockWithoutASchedule() {
        val action = ReconcileAction.Register(
            null, AlarmExecutor.REMINDER_QUEUE_ALARM, 1000L, AlarmKind.EXACT,
        )

        assertEquals(RegistrationMethod.ALARM_CLOCK, AlarmExecutor.registrationMethod(action))
    }

    @Test
    fun maintenanceAnchorsKeepTheirOriginalRegistrationMethods() {
        val dayRoll = ReconcileAction.Register(null, AnchorIds.DAY_ROLL, 1000L, AlarmKind.WINDOW)
        val exactAnchor = ReconcileAction.Register(null, "maintenance", 1000L, AlarmKind.EXACT)

        assertEquals(RegistrationMethod.WINDOW, AlarmExecutor.registrationMethod(dayRoll))
        assertEquals(RegistrationMethod.EXACT_IDLE, AlarmExecutor.registrationMethod(exactAnchor))
    }

    @Test
    fun inexactFallbackDoesNotBecomeAnAlarmClock() {
        val task = ReconcileAction.RegisterItem("task", 1000L, AlarmKind.WINDOW)
        val habit = ReconcileAction.Register("habit", "habit#1", 1000L, AlarmKind.WINDOW)
        val queue = ReconcileAction.Register(
            null, AlarmExecutor.REMINDER_QUEUE_ALARM, 1000L, AlarmKind.WINDOW,
        )

        assertEquals(RegistrationMethod.WINDOW, AlarmExecutor.registrationMethod(task))
        assertEquals(RegistrationMethod.WINDOW, AlarmExecutor.registrationMethod(habit))
        assertEquals(RegistrationMethod.WINDOW, AlarmExecutor.registrationMethod(queue))
    }
}
