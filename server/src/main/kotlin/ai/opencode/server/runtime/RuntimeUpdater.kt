package ai.opencode.server.runtime

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.files.sha256Hex
import ai.opencode.core.log.AppLog
import ai.opencode.core.sharing.shared
import ai.opencode.server.ServerSharedKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

private fun JsonObject.stringValue(key: String): String? = this[key]?.jsonPrimitive?.content

internal fun parseRuntimeManifest(text: String): RuntimeUpdater.Manifest {
    val json = Json.parseToJsonElement(text).jsonObject
    val version = json.stringValue("version") ?: error("Manifest has no version")
    val artifacts = (json["artifacts"]?.jsonObject ?: error("Manifest has no artifacts")).entries.associate { (abi, value) ->
        val obj = value.jsonObject
        abi to RuntimeUpdater.Artifact(
            url = obj.stringValue("url") ?: error("Artifact has no URL"),
            sha256 = obj.stringValue("sha256") ?: error("Artifact has no checksum"),
            size = obj["size"]?.jsonPrimitive?.longOrNull ?: error("Artifact has no size"),
        )
    }
    return RuntimeUpdater.Manifest(version, artifacts)
}

/**
 * Optional runtime updates. A runtime is staged into app-private storage, size- and hash-checked,
 * and only then selected. Rollback clears the override so the bundled runtime runs again.
 */
class RuntimeUpdater {
    @Serializable
    data class Artifact(val url: String, val sha256: String, val size: Long)

    @Serializable
    data class Manifest(val version: String, val artifacts: Map<String, Artifact>)

    companion object {
        fun manifestUrl(context: android.content.Context): String {
            val id = context.resources.getIdentifier("runtime_manifest_url", "string", context.packageName)
            return if (id != 0) context.getString(id)
            else "https://raw.githubusercontent.com/aliaminchohan456/Flashcode-android/main/runtime-manifest.json"
        }

        const val EXECUTABLE = "libopencode_server.so"
        private const val STAGE_ROOT = "runtime-updates"
        private const val MAX_RUNTIME_BYTES = 300L * 1024 * 1024

        val Key = object : DependencyKey<RuntimeUpdater> {
            override val liveValue: RuntimeUpdater = RuntimeUpdater()
            override val testValue: RuntimeUpdater = RuntimeUpdater()
        }

        fun abi(): String =
            android.os.Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" } ?: "arm64-v8a"

        private fun safeVersion(version: String): String =
            version.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifEmpty { "runtime" }

        fun stageDir(context: android.content.Context, version: String, abi: String = abi()): File =
            File(File(File(context.filesDir, STAGE_ROOT), safeVersion(version)), abi)

        fun bundledVersion(context: android.content.Context): String =
            context.assets.open("opencode-runtime.json").use { input ->
                Json.parseToJsonElement(input.readBytes().decodeToString()).jsonObject["version"]?.jsonPrimitive?.content
                    ?: "unknown"
            }

        fun activeVersion(context: android.content.Context): String =
            shared(ServerSharedKeys.runtimeOverrideVersion).value.takeIf { it.isNotBlank() }?.let {
                verifyStaged(context, it) ?: bundledVersion(context)
            } ?: bundledVersion(context)

        fun verifyStaged(context: android.content.Context, version: String, abi: String = abi()): String? {
            val dir = stageDir(context, version, abi)
            val file = File(dir, EXECUTABLE)
            val manifestFile = File(dir, "manifest.json")
            if (!file.isFile || !manifestFile.isFile) return null
            if (!file.canExecute()) file.setExecutable(true, false)
            val manifest = runCatching { parseRuntimeManifest(manifestFile.readText()) }.getOrNull() ?: return null
            if (manifest.version != version) return null
            val artifact = manifest.artifacts[abi] ?: return null
            if (file.length() != artifact.size) return null
            return if (file.sha256Hex().equals(artifact.sha256, ignoreCase = true)) manifest.version else null
        }

        /** Deletes staged runtimes other than [keepVersions], and abandoned .part downloads. */
        fun cleanup(context: android.content.Context, vararg keepVersions: String) {
            val root = File(context.filesDir, STAGE_ROOT)
            val keep = keepVersions.filter { it.isNotBlank() }.map(::safeVersion).toSet()
            root.listFiles()?.forEach { entry ->
                if (entry.isDirectory && entry.name !in keep) entry.deleteRecursively()
                else if (entry.isFile && entry.name.endsWith(".part")) entry.delete()
            }
        }
    }

    suspend fun check(context: android.content.Context): Result<Manifest?> = withContext(Dispatchers.IO) {
        runCatching {
            val url = manifestUrl(context)
            require(url.startsWith("https://")) { "Runtime manifest must use HTTPS" }
            val request = Request.Builder().url(url).header("User-Agent", "flashcode-android").build()
            OkHttpClient().newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Runtime manifest request failed with HTTP " + response.code }
                val body = response.body.string()
                parseRuntimeManifest(body)
            }
        }
    }

    suspend fun download(manifest: Manifest, onProgress: suspend (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val context = dependency(AppContext)
            val currentAbi = abi()
            val artifact = manifest.artifacts[currentAbi]
                ?: throw IllegalStateException("No runtime for this device ABI")
            require(artifact.url.startsWith("https://")) { "Runtime download must use HTTPS" }
            require(artifact.size in 1..MAX_RUNTIME_BYTES) { "Runtime size is outside the supported range" }
            val dir = stageDir(context, manifest.version, currentAbi)
            dir.mkdirs()
            val target = File(dir, EXECUTABLE)
            val part = File(dir, EXECUTABLE + ".part")
            part.delete()
            val request = Request.Builder().url(artifact.url).header("User-Agent", "flashcode-android").build()
            try {
                OkHttpClient().newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "Runtime download failed with HTTP " + response.code }
                    val body = response.body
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
                                check(done <= artifact.size) { "Runtime download exceeded its advertised size" }
                                output.write(buffer, 0, read)
                                if (done - last >= 1024 * 1024 || (total > 0 && done == total)) {
                                    last = done
                                    onProgress(if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else 0f)
                                }
                            }
                        }
                    }
                }
                check(part.length() == artifact.size) { "Downloaded runtime has the wrong size" }
                check(part.sha256Hex().equals(artifact.sha256, ignoreCase = true)) { "Downloaded runtime failed its checksum" }
                if (!part.renameTo(target)) {
                    target.delete()
                    check(part.renameTo(target)) { "Couldn’t finish the runtime download" }
                }
                target.setExecutable(true, false)
                File(dir, "manifest.json").writeText(Json.encodeToString(manifest))
                cleanup(context, manifest.version, shared(ServerSharedKeys.runtimeOverrideVersion).value)
                AppLog.app.info { "runtime staged: version length=" + manifest.version.length }
                target
            } catch (error: Throwable) {
                part.delete()
                throw error
            }
        }
    }

    fun apply(context: android.content.Context, version: String): Result<Unit> = runCatching {
        check(verifyStaged(context, version) != null) { "Staged runtime failed verification" }
        shared(ServerSharedKeys.runtimeOverrideVersion).set(version)
        cleanup(context, version)
        Unit
    }

    fun rollback(context: android.content.Context) {
        shared(ServerSharedKeys.runtimeOverrideVersion).set("")
        cleanup(context)
    }
}
