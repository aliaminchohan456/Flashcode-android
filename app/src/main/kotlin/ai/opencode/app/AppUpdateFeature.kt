package ai.opencode.app

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.Reducer
import ai.opencode.feature.media.OpenURLClient
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Checks the project's latest GitHub release once per process. When it is newer than the running
 * app, the update bar opens the release notes; downloading stages and verifies the APK before the
 * user hands it to Android's package installer.
 */
class AppUpdateFeature : Reducer<AppUpdateFeature.State, AppUpdateFeature.Action> {
    data class Release(
        val tag: String,
        val version: String,
        val apkURL: String,
        val pageURL: String,
        val notes: String?,
        val size: Long,
        val digest: String,
        val publishedAt: String?,
    )

    data class State(
        val checked: Boolean = false,
        val status: Status = Status.Idle,
        val release: Release? = null,
        val downloaded: File? = null,
        val downloadedTag: String? = null,
        val progress: Float = 0f,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val error: String? = null,
        val dismissedTag: String? = null,
        /** The release-notes sheet opened from the bar. */
        val isPresented: Boolean = false,
    ) {
        enum class Status { Idle, Checking, Available, Downloading, Ready, Installing, Failed }

        val showsBar: Boolean get() = when (status) {
            Status.Available, Status.Downloading, Status.Ready, Status.Installing, Status.Failed ->
                release != null && dismissedTag != release.tag
            else -> false
        }
    }

    sealed interface Action {
        data object Check : Action
        data class Checked(val result: Result<Release?>) : Action
        data object DetailsTapped : Action
        data object DetailsDismissed : Action
        data object DownloadTapped : Action
        data class Progress(val fraction: Float, val downloadedBytes: Long, val totalBytes: Long) : Action
        data class Downloaded(val result: Result<File>) : Action
        data object InstallTapped : Action
        data class InstallFinished(val error: String?) : Action
        data object ReleasePageTapped : Action
        data object Dismissed : Action
    }

    override fun reduce(state: State, action: Action): Reduced<State, Action> = when (action) {
        Action.Check -> {
            if (state.checked && state.status != State.Status.Failed) return Reduced(state)
            val context = dependency(AppContext)
            Reduced(
                state.copy(checked = true, status = State.Status.Checking, error = null),
                Effect.run { send -> send(Action.Checked(withContext(Dispatchers.IO) { checkLatest(context) })) },
            )
        }
        is Action.Checked -> {
            val release = action.result.getOrNull()
            when {
                action.result.isFailure -> Reduced(
                    state.copy(
                        status = State.Status.Failed,
                        error = action.result.exceptionOrNull()?.message,
                    ),
                )
                release == null || !isNewerAppVersion(release.version, BuildConfig.VERSION_NAME) ->
                    Reduced(state.copy(status = State.Status.Idle, release = null, isPresented = false))
                else -> {
                    AppLog.app.info { "update available: version length=${release.version.length}" }
                    Reduced(
                        state.copy(
                            release = release,
                            status = if (state.downloadedTag == release.tag) State.Status.Ready else State.Status.Available,
                            error = null,
                        ),
                    )
                }
            }
        }
        Action.DetailsTapped -> Reduced(state.copy(isPresented = state.release != null))
        Action.DetailsDismissed -> Reduced(state.copy(isPresented = false))
        Action.DownloadTapped -> {
            val release = state.release ?: return Reduced(state)
            Reduced(
                state.copy(status = State.Status.Downloading, progress = 0f, downloadedBytes = 0L, totalBytes = 0L, error = null),
                Effect.run { send ->
                    withContext(Dispatchers.IO) { download(release) { fraction, done, total -> send(Action.Progress(fraction, done, total)) } }.fold(
                        onSuccess = { send(Action.Downloaded(Result.success(it))) },
                        onFailure = { send(Action.Downloaded(Result.failure(it))) },
                    )
                },
            )
        }
        is Action.Progress -> Reduced(state.copy(progress = action.fraction.coerceIn(0f, 1f), downloadedBytes = action.downloadedBytes, totalBytes = action.totalBytes))
        is Action.Downloaded -> {
            val file = action.result.getOrNull()
            if (file != null) {
                Reduced(
                    state.copy(
                        status = State.Status.Ready,
                        downloaded = file,
                        downloadedTag = state.release?.tag,
                        progress = 1f,
                        downloadedBytes = state.release?.size ?: 0L,
                        totalBytes = state.release?.size ?: 0L,
                    ),
                )
            } else {
                Reduced(
                    state.copy(
                        status = State.Status.Failed,
                        error = action.result.exceptionOrNull()?.message ?: "Download failed",
                    ),
                )
            }
        }
        Action.InstallTapped -> {
            val file = state.downloaded ?: return Reduced(state)
            Reduced(
                state.copy(status = State.Status.Installing, error = null),
                Effect.run { send ->
                    val error = runCatching { install(file) }.exceptionOrNull()?.message
                    send(Action.InstallFinished(error))
                },
            )
        }
        is Action.InstallFinished -> Reduced(
            state.copy(
                status = if (action.error == null) State.Status.Ready else State.Status.Failed,
                error = action.error,
                isPresented = action.error != null,
            ),
        )
        Action.ReleasePageTapped -> {
            val page = state.release?.pageURL ?: return Reduced(state)
            Reduced(state, Effect.run { dependency(OpenURLClient).open(page) })
        }
        Action.Dismissed -> Reduced(state.copy(dismissedTag = state.release?.tag, status = State.Status.Idle, isPresented = false))
    }

    private fun checkLatest(context: android.content.Context): Result<Release?> = runCatching {
        val client = OkHttpClient()
        fun resource(name: String, fallback: String): String {
            val id = context.resources.getIdentifier(name, "string", context.packageName)
            return if (id != 0) context.getString(id) else fallback
        }
        val releaseUrl = resource(
            "update_release_url",
            "https://api.github.com/repos/aliaminchohan456/Flashcode-android/releases/latest",
        )
        val prefix = resource("update_asset_prefix", "flashcode-")
        val request = Request.Builder()
            .url(releaseUrl)
            .header("User-Agent", "flashcode-android")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val detail = response.body.string().let { body ->
                    runCatching { Json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content }.getOrNull()
                }
                throw IllegalStateException("GitHub update check failed (HTTP ${response.code})${detail?.let { ": $it" }.orEmpty()}")
            }
            val body = response.body.string()
            val json = Json.parseToJsonElement(body).jsonObject
            val tag = json.string("tag_name") ?: error("Update response has no tag")
            val apk = (json["assets"]?.jsonArray ?: error("Update release has no assets"))
                .mapNotNull { it as? JsonObject }
                .firstOrNull { asset ->
                    asset.string("name")?.let { it.startsWith(prefix) && it.endsWith(".apk") } == true
                } ?: error("Update release has no FlashCode APK")
            val url = apk.string("browser_download_url") ?: error("Update asset has no download URL")
            val assetName = apk.string("name").orEmpty()
            val size = apk["size"]?.jsonPrimitive?.longOrNull ?: error("Update asset has no size")
            val digest = apk.string("digest")?.removePrefix("sha256:")?.lowercase()
                ?: error("Update asset has no SHA-256 digest")
            val version = Regex("v?\\d+\\.\\d+\\.\\d+").find(assetName)?.value?.removePrefix("v")
                ?: tag.removePrefix("v")
            Release(
                tag = tag,
                version = version,
                apkURL = url,
                pageURL = json.string("html_url") ?: "https://github.com/aliaminchohan456/Flashcode-android/releases/tag/$tag",
                notes = json.string("body")?.take(20_000),
                size = size,
                digest = digest,
                publishedAt = json.string("published_at"),
            )
        }
    }

    private suspend fun download(release: Release, onProgress: suspend (Float, Long, Long) -> Unit): Result<File> = runCatching {
        val context = dependency(AppContext)
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(directory, "flashcode-update-" + safeUpdateFileName(release.tag) + ".apk")
        val part = File(directory, "${target.name}.part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        val client = OkHttpClient()
        val request = Request.Builder().url(release.apkURL).header("User-Agent", "flashcode-android").build()
        try {
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Update download failed with HTTP ${response.code}" }
                val body = response.body
                val total = body.contentLength()
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReport >= 256 * 1024 || (total > 0 && downloaded == total)) {
                                lastReport = downloaded
                                onProgress(
                                    if (total > 0) (downloaded.toFloat() / total).coerceAtMost(1f) else 0f,
                                    downloaded,
                                    if (total > 0) total else release.size,
                                )
                            }
                        }
                        check(downloaded == release.size) { "Update size did not match" }
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual == release.digest) { "Update checksum did not match" }
            if (!part.renameTo(target)) {
                target.delete()
                check(part.renameTo(target)) { "Couldn’t finish the update download" }
            }
            directory.listFiles()
                ?.filter { it != target && it.name.startsWith("flashcode-update-") }
                ?.forEach { it.delete() }
            AppLog.app.info { "update downloaded: bytes=${target.length()}" }
            target
        } catch (error: Throwable) {
            part.delete()
            throw error
        }
    }

    private fun install(file: File) {
        check(file.isFile && file.length() > 0) { "The downloaded update is missing. Download it again." }
        val context = dependency(AppContext)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.devtools.files", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.content
}

internal fun safeUpdateFileName(value: String): String =
    value.replace(Regex("[^A-Za-z0-9._-]"), "-")
        .replace("..", "-")
        .trim('.', '-')
        .take(80)
        .ifEmpty { "latest" }

internal fun isNewerAppVersion(remote: String, current: String): Boolean {
    fun parse(value: String) = value.trim().removePrefix("v").substringBefore('-')
        .split('.').mapNotNull { it.toIntOrNull() }
    val remoteParts = parse(remote)
    val currentParts = parse(current)
    for (index in 0 until maxOf(remoteParts.size, currentParts.size)) {
        val next = remoteParts.getOrNull(index) ?: 0
        val installed = currentParts.getOrNull(index) ?: 0
        if (next != installed) return next > installed
    }
    return false
}
