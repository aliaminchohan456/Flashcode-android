package ai.opencode.server.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafFolderBridgeTests {
    @Test
    fun mirrorNamesCannotEscapeTheirFolder() {
        assertTrue(isSafeMirrorName("notes.txt"))
        assertTrue(isSafeMirrorName("folder name"))
        assertFalse(isSafeMirrorName(".."))
        assertFalse(isSafeMirrorName("."))
        assertFalse(isSafeMirrorName(""))
        assertFalse(isSafeMirrorName("../notes.txt"))
        assertFalse(isSafeMirrorName("folder/notes.txt"))
        assertFalse(isSafeMirrorName("folder\\notes.txt"))
        assertFalse(isSafeMirrorName("bad\u0000name"))
    }
}
