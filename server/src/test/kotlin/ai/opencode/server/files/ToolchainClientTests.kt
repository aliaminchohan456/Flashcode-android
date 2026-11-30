package ai.opencode.server.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolchainClientTests {
    private fun manifest(abi: String) = ToolchainClient.Manifest(
        version = "termux-test",
        url = "https://example.com/toolchain.zip",
        sha256 = "abc",
        size = 1,
        abi = abi,
    )

    @Test
    fun onlyInstallsTheRuntimeAbi() {
        assertTrue(ToolchainClient.compatible(manifest("arm64-v8a"), "arm64-v8a"))
        assertFalse(ToolchainClient.compatible(manifest("arm64-v8a"), "x86_64"))
    }

    @Test
    fun anOlderManifestWithoutAbiStillWorks() {
        assertTrue(ToolchainClient.compatible(manifest(""), "x86_64"))
    }
}
