package ai.opencode.app

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.Reducer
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

/** Hands a downloaded update APK to Android's package installer. */
fun interface UpdateInstaller {
    fun install(file: File)

    companion object Key : DependencyKey<UpdateInstaller> {
        override val liveValue: UpdateInstaller = UpdateInstaller { file -> launchInstaller(dependency(AppContext), file) }
        override val testValue: UpdateInstaller = UpdateInstaller {}
    }
}

/**
 * Checks the project's latest GitHub release once per process. When it is newer than the running
 * app, the user can download the APK in the app with progress and then hand it to Android's
 * installer. Nothing is fetched unless the check runs, and nothing is installed without a tap.
 * Once handed off, the offer stays up with a busy Install button until the installer returns or
 * the app is replaced; only the explicit dismiss or an updated build removes it on its own.
 */
class AppUpdateFeature : Reducer<AppUpdateFeature.State, AppUpdateFeature.Action> {
    data class Release(
        val tag: String,
        val version: String,
        val apkURL: String,
        val size: Long?,
        val digest: String?,
    )

    data class State(
        val checked: Boolean = false,
        val status: Status = Status.Idle,
        val release: Release? = null,
        val downloaded: File? = null,
        val downloadedTag: String? = null,
        val progress: Float = 0f,
        val error: String? = null,
        val dismissedTag: String? = null,
    ) {
        enum class Status { Idle, Checking, Available, Downloading, Ready, Installing, Failed }

        val showsBar: Boolean get() = when (status) {
            Status.Available, Status.Downloading, Status.Ready, Status.Installing, Status.Failed ->
                release != null && dismissedTag != release!!.tag
            else -> false
        }

        /** A finished check may run again on the next foreground or manual request; work in flight may not. */
        internal val canStartCheck: Boolean get() = status == Status.Idle
    }

    sealed interface Action {
        data object Check : Action
        data class Checked(val result: Result<Release?>) : Action
        data object DownloadTapped : Action
        data class Progress(val fraction: Float) : Action
        data class Downloaded(val result: Result<File>) : Action
        data object InstallTapped : Action
        /** The system installer closed and this app came back to the foreground without being replaced. */
        data object InstallerReturned : Action
        data object Dismissed : Action
    }

    override fun reduce(state: State, action: Action): Reduced<State, Action> = when (action) {
        Action.Check -> {
            if (!state.canStartCheck) return Reduced(state)
            val context = dependency(AppContext)
            Reduced(
                state.copy(checked = true, status = State.Status.Checking, error = null),
                Effect.run { send -> send(Action.Checked(withContext(Dispatchers.IO) { checkLatest(context) })) },
            )
        }
        is Action.Checked -> {
            if (state.status == State.Status.Installing) return Reduced(state)
            val release = action.result.getOrNull()
            when {
                action.result.isFailure -> Reduced(state.copy(status = State.Status.Idle, error = action.result.exceptionOrNull()?.message))
                release == null -> Reduced(state.copy(status = State.Status.Idle))
                !isNewer(release.version, BuildConfig.VERSION_NAME) -> Reduced(state.copy(status = State.Status.Idle, release = null))
                else -> {
                    AppLog.app.info { "update available: version length=${release.version.length}" }
                    Reduced(
                        state.copy(release = release, status = if (state.downloadedTag == release.tag) State.Status.Ready else State.Status.Available, error = null),
                    )
                }
            }
        }
        Action.DownloadTapped -> {
            val release = state.release ?: return Reduced(state)
            Reduced(
                state.copy(status = State.Status.Downloading, progress = 0f, error = null),
                Effect.run { send -> withContext(Dispatchers.IO) { download(release) { send(Action.Progress(it)) } }.fold(
                    onSuccess = { send(Action.Downloaded(Result.success(it))) },
                    onFailure = { send(Action.Downloaded(Result.failure(it))) },
                ) },
            )
        }
        is Action.Progress -> Reduced(state.copy(progress = action.fraction))
        is Action.Downloaded -> {
            val file = action.result.getOrNull()
            if (file != null) Reduced(state.copy(status = State.Status.Ready, downloaded = file, downloadedTag = state.release?.tag, progress = 1f))
            else Reduced(
                state.copy(
                    status = State.Status.Failed,
                    error = action.result.exceptionOrNull()?.message ?: "Download failed",
                ),
            )
        }
        Action.InstallTapped -> {
            if (state.status != State.Status.Ready) return Reduced(state)
            val file = state.downloaded ?: return Reduced(state)
            val launched = runCatching { dependency(UpdateInstaller).install(file) }
            if (launched.isFailure) {
                val error = launched.exceptionOrNull()
                AppLog.app.notice("Couldn’t open update installer: ${error?.let { it::class.java.simpleName } ?: "unknown"}")
                Reduced(state)
            } else {
                Reduced(state.copy(status = State.Status.Installing))
            }
        }
        Action.InstallerReturned ->
            if (state.status == State.Status.Installing) Reduced(state.copy(status = State.Status.Ready)) else Reduced(state)
        Action.Dismissed -> Reduced(state.copy(dismissedTag = state.release?.tag, status = State.Status.Idle))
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
        val prefix = resource("update_asset_prefix", "flashcode-v")
        val request = Request.Builder()
            .url(releaseUrl)
            .header("User-Agent", "flashcode-android")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            val body = response.body?.string() ?: return@runCatching null
            val json = Json.parseToJsonElement(body).jsonObject
            val tag = json.string("tag_name") ?: return@runCatching null
            val apk = (json["assets"]?.jsonArray ?: return@runCatching null)
                .mapNotNull { it as? JsonObject }
                .firstOrNull { name ->
                    name.string("name")?.let { it.startsWith(prefix) && it.endsWith(".apk") } == true
                } ?: return@runCatching null
            val url = apk.string("browser_download_url") ?: return@runCatching null
            val assetName = apk.string("name").orEmpty()
            val version = Regex("v?\\d+\\.\\d+\\.\\d+").find(assetName)?.value?.removePrefix("v")
                ?: tag.removePrefix("v")
            Release(
                tag = tag,
                version = version,
                apkURL = url,
                size = apk["size"]?.jsonPrimitive?.longOrNull,
                digest = apk.string("digest"),
            )
        }
    }

    private suspend fun download(release: Release, onProgress: suspend (Float) -> Unit): Result<File> = runCatching {
        val context = dependency(AppContext)
        val directory = File(context.cacheDir, "updates")
        val file = File(directory, "flashcode-update-${release.tag}.apk")
        val client = OkHttpClient()
        val request = Request.Builder().url(release.apkURL).header("User-Agent", "flashcode-android").build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Update download failed with HTTP ${response.code}" }
            val body = response.body ?: error("Empty update response")
            val total = body.contentLength()
            directory.mkdirs()
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastReport = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReport >= 256 * 1024 || (total > 0 && downloaded == total)) {
                            lastReport = downloaded
                            onProgress(if (total > 0) (downloaded.toFloat() / total).coerceAtMost(1f) else 0f)
                        }
                    }
                }
            }
            val expected = release.digest?.removePrefix("sha256:")?.lowercase()
            if (expected != null) {
                val actual = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
                check(actual == expected) { "Update checksum did not match" }
            }
            AppLog.app.info { "update downloaded: bytes=${file.length()}" }
            file
        }
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.content

    private fun isNewer(remote: String, current: String): Boolean {
        fun parse(value: String) = value.trim().removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }
        val r = parse(remote)
        val c = parse(current)
        for (i in 0 until maxOf(r.size, c.size)) {
            val rv = r.getOrNull(i) ?: 0
            val cv = c.getOrNull(i) ?: 0
            if (rv != cv) return rv > cv
        }
        return false
    }

    companion object {
        /** The check and the download both run off the main thread. */
        suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
    }
}

private fun launchInstaller(context: android.content.Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.devtools.files", file)
    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}
