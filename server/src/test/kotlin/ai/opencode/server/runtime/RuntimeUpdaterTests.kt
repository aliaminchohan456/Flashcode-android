package ai.opencode.server.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeUpdaterTests {
    @Test
    fun parsesThePinnedRuntimeManifestShape() {
        val manifest = parseRuntimeManifest(
            """
            {
              "version": "2.4.1-android",
              "artifacts": {
                "arm64-v8a": {
                  "url": "https://example.com/runtime.so",
                  "sha256": "abc",
                  "size": 42
                }
              }
            }
            """.trimIndent(),
        )
        assertEquals("2.4.1-android", manifest.version)
        assertEquals(42L, manifest.artifacts.getValue("arm64-v8a").size)
        assertEquals("https://example.com/runtime.so", manifest.artifacts.getValue("arm64-v8a").url)
    }

    @Test
    fun rejectsAManifestWithoutArtifacts() {
        val failure = runCatching { parseRuntimeManifest("""{"version":"2.4.1-android"}""") }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure!!.message.orEmpty().contains("artifacts"))
    }
}
