package ai.opencode.core.files

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class FileHashingTests {
    @Test
    fun sha256MatchesTheKnownVectorWithoutLoadingTheFile() {
        val file = File.createTempFile("flashcode-hash", ".txt")
        try {
            file.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", file.sha256Hex())
        } finally {
            file.delete()
        }
    }
}
