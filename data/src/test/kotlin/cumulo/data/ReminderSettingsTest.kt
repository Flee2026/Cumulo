package cumulo.data

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.data.repo.SettingsRepository
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ReminderSettingsTest {
    @Test
    fun repeatSettingsPersistAcrossRepositoryRecreationAndExport() {
        val memory = SettingsMemory()
        val settings = SettingsRepository(memory.db)
        assertEquals(6, settings.repeatCount())
        assertEquals(3, settings.repeatIntervalMinutes())
        settings.setRepeatCount(9)
        settings.setRepeatIntervalMinutes(4)

        val reopened = SettingsRepository(memory.db)
        assertEquals(9, reopened.repeatPolicy().totalCount)
        assertEquals(240_000L, reopened.repeatPolicy().intervalMs)
        assertEquals("9", reopened.exportable()[SettingsRepository.Keys.REMINDER_REPEAT_COUNT])
        assertEquals("4", reopened.exportable()[SettingsRepository.Keys.REMINDER_REPEAT_INTERVAL_MINUTES])
        assertFalse(reopened.exportable().containsKey("last_notification_posted_at"))
    }

    @Test
    fun invalidChangesLeaveSavedPreferencesUntouchedAndInvalidStoredValuesUseDefaults() {
        val memory = SettingsMemory()
        val settings = SettingsRepository(memory.db)
        settings.setRepeatCount(7)
        settings.setRepeatIntervalMinutes(5)
        for (count in listOf(0, -1, 100)) assertThrows(IllegalArgumentException::class.java) {
            settings.setRepeatCount(count)
        }
        for (minutes in listOf(0, -1, 1441)) assertThrows(IllegalArgumentException::class.java) {
            settings.setRepeatIntervalMinutes(minutes)
        }
        assertEquals(7, settings.repeatCount())
        assertEquals(5, settings.repeatIntervalMinutes())
        memory.values[SettingsRepository.Keys.REMINDER_REPEAT_COUNT] = "wrong"
        memory.values[SettingsRepository.Keys.REMINDER_REPEAT_INTERVAL_MINUTES] = "2147483648"
        assertEquals(6, settings.repeatCount())
        assertEquals(3, settings.repeatIntervalMinutes())
    }

    private class SettingsMemory {
        val values = mutableMapOf<String, String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            when (method.name) {
                "query" -> {
                    val bindings = args!![1] as Array<*>
                    val value = values[bindings[0] as String]
                    Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, m, _ ->
                        when (m.name) {
                            "moveToFirst" -> value != null
                            "isNull" -> value == null
                            "getString" -> value
                            "close" -> null
                            else -> error("Unexpected cursor operation: ${m.name}")
                        }
                    } as Cursor
                }
                "execSQL" -> {
                    val bindings = args!![1] as Array<*>
                    values[bindings[0] as String] = bindings[1] as String
                    null
                }
                else -> error("Unexpected database operation: ${method.name}")
            }
        } as SupportSQLiteDatabase
    }
}
