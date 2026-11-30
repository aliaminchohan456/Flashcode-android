package ai.opencode.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateFeatureTests {
    @Test
    fun comparesNumericReleaseVersions() {
        assertTrue(isNewerAppVersion("1.2.3", "1.2.2"))
        assertTrue(isNewerAppVersion("0.1.12", "0.1.9"))
        assertTrue(isNewerAppVersion("v2.0.0", "1.99.99"))
        assertFalse(isNewerAppVersion("1.2.3-dev", "1.2.3"))
        assertFalse(isNewerAppVersion("v1.0.0", "1.0.0"))
    }

    @Test
    fun downloadNamesNeverContainPathSeparators() {
        val name = safeUpdateFileName("../../v1.2.3/evil")
        assertFalse(name.contains('/'))
        assertFalse(name.contains('\\'))
        assertFalse(name.contains(".."))
    }
}
