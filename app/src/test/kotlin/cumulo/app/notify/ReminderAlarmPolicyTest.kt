package cumulo.app.notify

import android.app.NotificationManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderAlarmPolicyTest {
    @Test fun `alarm playback follows the system interruption filter`() {
        assertTrue(ReminderAlarmService.alarmPolicyAllows(NotificationManager.INTERRUPTION_FILTER_ALL, 0))
        assertTrue(ReminderAlarmService.alarmPolicyAllows(NotificationManager.INTERRUPTION_FILTER_ALARMS, 0))
        assertTrue(ReminderAlarmService.alarmPolicyAllows(NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS))
        assertFalse(ReminderAlarmService.alarmPolicyAllows(NotificationManager.INTERRUPTION_FILTER_PRIORITY, 0))
        assertFalse(ReminderAlarmService.alarmPolicyAllows(NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            NotificationManager.Policy.PRIORITY_CATEGORY_MEDIA))
        assertFalse(ReminderAlarmService.alarmPolicyAllows(NotificationManager.INTERRUPTION_FILTER_NONE,
            NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS))
        assertFalse(ReminderAlarmService.alarmPolicyAllows(NotificationManager.INTERRUPTION_FILTER_UNKNOWN, 0))
    }

    @Test fun `confirmed alarm pattern replaces only the old app default`() {
        val expected = longArrayOf(0, 800, 200, 800)
        assertArrayEquals(expected, ReminderAlarmService.alarmPattern(null))
        assertArrayEquals(expected, ReminderAlarmService.alarmPattern(longArrayOf(0, 120, 80, 120)))
        assertArrayEquals(expected, ReminderAlarmService.alarmPattern(longArrayOf(0, 400, 150, 400)))
        assertArrayEquals(expected, ReminderAlarmService.alarmPattern(expected))
        val custom = longArrayOf(100, 600, 300, 600)
        assertArrayEquals(custom, ReminderAlarmService.alarmPattern(custom))
    }
}
