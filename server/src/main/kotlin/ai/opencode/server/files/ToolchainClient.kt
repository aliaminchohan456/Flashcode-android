package ai.opencode.server.files

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.sharing.shared
import ai.opencode.server.ServerSharedKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Optional downloadable Android toolchain: git, ripgrep, node, python and util-linux/script. */
class ToolchainClient {
    @Serializable
    data class Manifest(val version: String, val url: String, val sha256: String, val size: Long)

    companion object {
        const val MANIFEST_URL =
            "https://raw.githubusercontent.com/aliaminchohan456/Flashcode-android/main/toolchain-manifest.json"

        fun root(context: android.content.Context): File = File(context.filesDir, "toolchain")

        fun installedVersion(context: android.content.Context): String {
            val marker = File(root(context), "manifest.json")
            return if (marker.isFile) shared(ServerSharedKeys.toolchainVersion).value else ""
        }

        val Key = object : DependencyKey<ToolchainClient> {
            override val liveValue: ToolchainClient = ToolchainClient()
            override val testValue: ToolchainClient = ToolchainClient()
        }
    }

    suspend fun check(): Result<Manifest?> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(MANIFEST_URL).header("User-Agent", "flashcode-android").build()
            OkHttpClient().newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val body = response.body?.string() ?: return@runCatching null
                Json { ignoreUnknownKeys = true }.decodeFromString<Manifest>(body)
            }
        }
    }

    suspend fun download(manifest: Manifest, onProgress: suspend (Float) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val context = dependency(AppContext)
                val zip = File(context.cacheDir, "toolchain-${manifest.version}.zip")
                val request = Request.Builder().url(manifest.url).header("User-Agent", "flashcode-android").build()
                OkHttpClient().newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "Toolchain download failed with HTTP ${response.code}" }
                    val body = response.body ?: error("Empty toolchain response")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        zip.outputStream().use { output ->
                            val buffer = ByteArray(128 * 1024)
                            var read: Int
                            var done = 0L
                            var last = 0L
                            while (input.read(buffer).also { read = it } >= 0) {
                                output.write(buffer, 0, read)
                                done += read
                                if (done - last >= 512 * 1024 || (total > 0 && done == total)) {
                                    last = done
                                    onProgress(if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else 0f)
                                }
                            }
                        }
                    }
                }
                check(zip.length() == manifest.size) { "Toolchain has the wrong size" }
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(128 * 1024)
                zip.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                check(hash.equals(manifest.sha256, ignoreCase = true)) { "Toolchain failed its checksum" }
                val target = root(context)
                target.mkdirs()
                ZipFile(zip).use { archive ->
                    val entries = archive.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val usr = File(target, "usr")
                        val file = File(usr, entry.name)
                        if (!file.canonicalPath.startsWith(usr.canonicalPath)) continue
                        if (entry.isDirectory) file.mkdirs() else {
                            file.parentFile?.mkdirs()
                            archive.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
                        }
                    }
                }
                Runtime.getRuntime().exec(arrayOf("chmod", "-R", "755", File(File(target, "usr"), "bin").path)).waitFor()
                File(target, "manifest.json").writeText(Json.encodeToString(manifest))
                shared(ServerSharedKeys.toolchainVersion).set(manifest.version)
                AppLog.app.info { "toolchain installed: ${manifest.version}" }
                target
            }
        }

    fun remove(context: android.content.Context) {
        root(context).deleteRecursively()
        shared(ServerSharedKeys.toolchainVersion).set("")
    }
}
