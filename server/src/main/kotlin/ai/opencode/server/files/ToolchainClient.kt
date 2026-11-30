package ai.opencode.server.files

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.files.sha256Hex
import ai.opencode.core.log.AppLog
import ai.opencode.core.sharing.shared
import ai.opencode.server.ServerSharedKeys
import ai.opencode.server.runtime.RuntimeUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** Optional downloadable Android toolchain: git, ripgrep, node, python and util-linux/script. */
class ToolchainClient {
    @Serializable
    data class Manifest(
        val version: String,
        val url: String,
        val sha256: String,
        val size: Long,
        val abi: String = "",
    )

    companion object {
        const val MANIFEST_URL =
            "https://raw.githubusercontent.com/aliaminchohan456/Flashcode-android/main/toolchain-manifest.json"
        private const val MAX_TOOLCHAIN_BYTES = 500L * 1024 * 1024
        private const val MAX_ENTRIES = 20_000
        private const val MAX_UNCOMPRESSED_BYTES = 1L * 1024 * 1024 * 1024

        fun root(context: android.content.Context): File = File(context.filesDir, "toolchain")

        fun installedVersion(context: android.content.Context): String {
            val marker = File(root(context), "manifest.json")
            return if (marker.isFile) shared(ServerSharedKeys.toolchainVersion).value else ""
        }

        fun compatible(manifest: Manifest, abi: String = RuntimeUpdater.abi()): Boolean =
            manifest.abi.isBlank() || manifest.abi == abi

        val Key = object : DependencyKey<ToolchainClient> {
            override val liveValue: ToolchainClient = ToolchainClient()
            override val testValue: ToolchainClient = ToolchainClient()
        }
    }

    suspend fun check(): Result<Manifest?> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(MANIFEST_URL).header("User-Agent", "flashcode-android").build()
            OkHttpClient().newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Toolchain manifest request failed with HTTP " + response.code }
                val body = response.body?.string() ?: return@runCatching null
                Json { ignoreUnknownKeys = true }.decodeFromString<Manifest>(body)
            }
        }
    }

    suspend fun download(manifest: Manifest, onProgress: suspend (Float) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(manifest.url.startsWith("https://")) { "Toolchain download must use HTTPS" }
                require(compatible(manifest)) {
                    "This toolchain is for " + manifest.abi + ", not " + RuntimeUpdater.abi()
                }
                require(manifest.size in 1..MAX_TOOLCHAIN_BYTES) { "Toolchain size is outside the supported range" }
                val context = dependency(AppContext)
                val zip = File(context.cacheDir, "toolchain-" + manifest.version.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".zip")
                val part = File(zip.path + ".part")
                part.delete()
                val request = Request.Builder().url(manifest.url).header("User-Agent", "flashcode-android").build()
                try {
                    OkHttpClient().newCall(request).execute().use { response ->
                        check(response.isSuccessful) { "Toolchain download failed with HTTP " + response.code }
                        val body = response.body ?: error("Empty toolchain response")
                        val total = body.contentLength()
                        body.byteStream().use { input ->
                            part.outputStream().use { output ->
                                val buffer = ByteArray(128 * 1024)
                                var done = 0L
                                var last = 0L
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    done += read
                                    check(done <= manifest.size) { "Toolchain download exceeded its advertised size" }
                                    output.write(buffer, 0, read)
                                    if (done - last >= 512 * 1024 || (total > 0 && done == total)) {
                                        last = done
                                        onProgress(if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else 0f)
                                    }
                                }
                            }
                        }
                    }
                    check(part.length() == manifest.size) { "Toolchain has the wrong size" }
                    check(part.sha256Hex().equals(manifest.sha256, ignoreCase = true)) { "Toolchain failed its checksum" }
                    if (!part.renameTo(zip)) {
                        zip.delete()
                        check(part.renameTo(zip)) { "Couldn’t finish the toolchain download" }
                    }
                    install(context, zip, manifest)
                } catch (error: Throwable) {
                    part.delete()
                    throw error
                }
            }
        }

    private fun install(context: android.content.Context, zip: File, manifest: Manifest): File {
        val target = root(context)
        val staging = File(context.filesDir, "toolchain-staging-" + UUID.randomUUID())
        val backup = File(context.filesDir, "toolchain-old-" + UUID.randomUUID())
        try {
            staging.mkdirs()
            val usr = File(staging, "usr").apply { mkdirs() }
            val usrRoot = usr.canonicalFile
            var entries = 0
            var totalBytes = 0L
            ZipFile(zip).use { archive ->
                val iterator = archive.entries()
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    entries++
                    check(entries <= MAX_ENTRIES) { "Toolchain archive has too many files" }
                    val file = File(usr, entry.name).canonicalFile
                    check(file.path == usrRoot.path || file.path.startsWith(usrRoot.path + File.separator)) {
                        "Toolchain archive contains an unsafe path"
                    }
                    if (entry.isDirectory) {
                        file.mkdirs()
                    } else {
                        totalBytes += entry.size.coerceAtLeast(0)
                        check(totalBytes <= MAX_UNCOMPRESSED_BYTES) { "Toolchain archive is too large after extraction" }
                        file.parentFile?.mkdirs()
                        archive.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
                    }
                }
            }
            val bin = File(staging, "usr/bin")
            if (bin.isDirectory) {
                bin.walkTopDown().filter(File::isFile).forEach { it.setExecutable(true, false) }
                runCatching { Runtime.getRuntime().exec(arrayOf("chmod", "-R", "755", bin.path)).waitFor() }
            }
            File(staging, "manifest.json").writeText(Json.encodeToString(manifest))
            if (target.exists() && !target.renameTo(backup)) error("Couldn’t replace the installed toolchain")
            if (!staging.renameTo(target)) {
                if (backup.exists()) backup.renameTo(target)
                error("Couldn’t install the toolchain")
            }
            backup.deleteRecursively()
            zip.delete()
            shared(ServerSharedKeys.toolchainVersion).set(manifest.version)
            AppLog.app.info { "toolchain installed: " + manifest.version }
            cleanup(context)
            return target
        } catch (error: Throwable) {
            staging.deleteRecursively()
            if (backup.exists() && !target.exists()) backup.renameTo(target)
            throw error
        }
    }

    private fun cleanup(context: android.content.Context) {
        context.cacheDir.listFiles()?.filter { it.name.startsWith("toolchain-") && it.name.endsWith(".zip") }
            ?.forEach { it.delete() }
        context.filesDir.listFiles()
            ?.filter { it.name.startsWith("toolchain-staging-") || it.name.startsWith("toolchain-old-") }
            ?.forEach { it.deleteRecursively() }
    }

    fun remove(context: android.content.Context) {
        root(context).deleteRecursively()
        cleanup(context)
        shared(ServerSharedKeys.toolchainVersion).set("")
    }
}
