package cumulo.ui.pages

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsReleaseTest {
    @Test fun `release tags compare against app version without the build code`() {
        assertTrue(isReleaseNewer("1.0.0", "v1.0.1"))
        assertTrue(isReleaseNewer("1.0.9", "1.1.0"))
        assertFalse(isReleaseNewer("1.0.0", "v1.0.0"))
        assertFalse(isReleaseNewer("1.2.0", "v1.1.9"))
        assertFalse(isReleaseNewer("未知", "v1.2.0"))
    }
}
