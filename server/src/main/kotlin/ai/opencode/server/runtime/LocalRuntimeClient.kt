package ai.opencode.server.runtime

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.sharing.SharedKey
import ai.opencode.core.sharing.shared
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.ServerSharedKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

interface LocalRuntimeClient {
    data class State(
        val status: Status = Status.Stopped,
        val version: String? = null,
        val detail: String? = null,
        val server: OpenCodeServer? = null,
    ) {
        enum class Status { Unsupported, Stopped, Starting, Healthy, Failed }
    }

    val state: StateFlow<State>

    val isAvailable: Boolean

    val hasAllFilesAccess: Boolean

    fun requestAllFilesAccess()

    fun folderBrowserRoot(server: OpenCodeServer): String?

    suspend fun createWorkspace(name: String): Result<String>

    suspend fun ensureStarted(): OpenCodeServer

    /** Stops the running engine and starts it again with the selected runtime. */
    suspend fun restart(): OpenCodeServer

    fun stop()

    fun isLocal(server: OpenCodeServer): Boolean

    companion object Key : DependencyKey<LocalRuntimeClient> {
        override val liveValue: LocalRuntimeClient by lazy { AndroidLocalRuntimeClient(dependency(AppContext)) }
        override val testValue: LocalRuntimeClient = object : LocalRuntimeClient {
            override val state = MutableStateFlow(State())
            override val isAvailable: Boolean = false
            override val hasAllFilesAccess: Boolean = true
            override fun requestAllFilesAccess() = Unit
            override fun folderBrowserRoot(server: OpenCodeServer): String? = null
            override suspend fun createWorkspace(name: String): Result<String> = Result.failure(IllegalStateException("Local runtime is unavailable in tests"))
            override suspend fun ensureStarted(): OpenCodeServer = error("Local runtime is unavailable in tests")
            override suspend fun restart(): OpenCodeServer = ensureStarted()
            override fun stop() = Unit
            override fun isLocal(server: OpenCodeServer): Boolean = false
        }
    }
}

object LocalRuntimeKeys {
    val password = SharedKey.keychain<String?>("local-runtime-password", null)

    /** The last loopback port this install used, reused when it is still free. */
    val port = SharedKey.appStorage("local-runtime-port", 0)
}

private class AndroidLocalRuntimeClient(
    private val context: android.content.Context,
) : LocalRuntimeClient {
    private val process = AtomicReference<Process?>(null)
    private val privateWorkspacePath = File(context.filesDir, "runtime/home/workspaces").path
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(LocalRuntimeClient.State())
    override val state = mutableState.asStateFlow()
    private val watchdog = java.util.concurrent.Executors.newSingleThreadScheduledExecutor().apply {
        scheduleWithFixedDelay({
            val current = process.get()
            if (current != null && !current.isAlive && mutableState.value.status == LocalRuntimeClient.State.Status.Healthy) {
                process.compareAndSet(current, null)
                mutableState.value = LocalRuntimeClient.State(
                    status = LocalRuntimeClient.State.Status.Failed,
                    detail = "The local engine stopped unexpectedly (exit ${current.exitValue()}).",
                )
            }
        }, 5, 5, java.util.concurrent.TimeUnit.SECONDS)
    }
    override val isAvailable: Boolean
        get() = File(context.applicationInfo.nativeLibraryDir, EXECUTABLE).isFile
    override val hasAllFilesAccess: Boolean
        get() = android.os.Build.VERSION.SDK_INT < 30 || android.os.Environment.isExternalStorageManager()

    override fun requestAllFilesAccess() {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            android.net.Uri.parse("package:${context.packageName}"),
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            context.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:${context.packageName}"),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    override fun folderBrowserRoot(server: OpenCodeServer): String? = when {
        !isLocal(server) -> null
        hasAllFilesAccess &&
            android.os.Environment.getExternalStorageState() == android.os.Environment.MEDIA_MOUNTED ->
            android.os.Environment.getExternalStorageDirectory().path
        else -> privateWorkspacePath
    }

    override suspend fun createWorkspace(name: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleaned = name.trim()
            require(cleaned.isNotEmpty() && cleaned.length <= 80)
            require(cleaned != "." && cleaned != ".." && cleaned.none { it == '/' || it == '\\' || it == '\u0000' })
            val slug = cleaned
                .replace(Regex("\\s+"), "-")
                .replace(Regex("[^\\p{L}\\p{N}._-]"), "-")
                .trim('-', '.')
                .take(60)
                .ifEmpty { "workspace" }
            val root = File(context.filesDir, "runtime/home/workspaces").canonicalFile
            check(root.mkdirs() || root.isDirectory)
            var suffix = 0
            var directory = File(root, slug)
            while (directory.exists()) {
                suffix++
                directory = File(root, "$slug-$suffix")
            }
            check(directory.mkdirs())
            check(directory.canonicalFile.parentFile == root)
            directory.canonicalFile.path
        }
    }

    override suspend fun ensureStarted(): OpenCodeServer = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = process.get()
            if (current?.isAlive == true) {
                mutableState.value.server?.let { return@withContext it }
                stopProcess()
            }
            val currentAbi = android.os.Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
            val overrideVersion = shared(ServerSharedKeys.runtimeOverrideVersion).value
            val stagedVersion = overrideVersion.takeIf { it.isNotBlank() }?.let {
                RuntimeUpdater.verifyStaged(context, it, currentAbi ?: RuntimeUpdater.abi())
            }
            val executable = if (stagedVersion != null) {
                File(RuntimeUpdater.stageDir(context, overrideVersion, currentAbi ?: RuntimeUpdater.abi()), EXECUTABLE)
            } else {
                File(context.applicationInfo.nativeLibraryDir, EXECUTABLE)
            }
            if (!executable.isFile) {
                val supported = currentAbi != null
                val detail = if (supported) {
                    "The local OpenCode runtime is missing from this install. Reinstall the app and try again."
                } else {
                    "This device does not have a compatible local OpenCode runtime."
                }
                mutableState.value = LocalRuntimeClient.State(
                    status = if (supported) LocalRuntimeClient.State.Status.Failed else LocalRuntimeClient.State.Status.Unsupported,
                    detail = detail,
                )
                throw IOException(detail)
            }
            val expectedVersion = try {
                if (stagedVersion != null) overrideVersion else verifyBundledRuntime(executable)
            } catch (error: Exception) {
                val detail = error.message ?: "The local engine failed its integrity check."
                mutableState.value = LocalRuntimeClient.State(status = LocalRuntimeClient.State.Status.Failed, detail = detail)
                throw IOException(detail, error)
            }
            mutableState.value = LocalRuntimeClient.State(status = LocalRuntimeClient.State.Status.Starting)
            val port = choosePort()
            lateinit var home: File
            lateinit var password: String
            lateinit var environment: Map<String, String>
            try {
                home = File(context.filesDir, "runtime/home").canonicalFile
                val temporary = File(context.cacheDir, "runtime/tmp").canonicalFile
                val workspace = File(home, "workspace")
                val workspaces = File(home, "workspaces")
                val config = File(home, ".config/opencode")
                listOf(home, temporary, workspace, workspaces, config, File(home, ".local/share"), File(home, ".cache"), File(home, ".local/state"))
                    .forEach { if (!it.mkdirs() && !it.isDirectory) throw IOException("Couldn’t create local runtime storage.") }
                writeConfig(config)
                password = shared(LocalRuntimeKeys.password).value ?: newPassword().also {
                    shared(LocalRuntimeKeys.password).set(it)
                }
                val toolchainBin = File(context.filesDir, "toolchain/usr/bin")
                val toolchainLib = File(context.filesDir, "toolchain/usr/lib")
                val path = buildList {
                    if (toolchainBin.isDirectory) add(toolchainBin.path)
                    add(context.applicationInfo.nativeLibraryDir)
                    add("/system/bin")
                }.joinToString(":")
                val libraryPath = if (toolchainLib.isDirectory) {
                    mapOf("LD_LIBRARY_PATH" to toolchainLib.path)
                } else emptyMap()
                environment = mapOf(
                    "HOME" to home.path,
                    "TMPDIR" to temporary.path,
                    "PATH" to path,
                    "SHELL" to "/system/bin/sh",
                    "XDG_CONFIG_HOME" to File(home, ".config").path,
                    "XDG_DATA_HOME" to File(home, ".local/share").path,
                    "XDG_CACHE_HOME" to File(home, ".cache").path,
                    "XDG_STATE_HOME" to File(home, ".local/state").path,
                    "OPENCODE_CONFIG_DIR" to config.path,
                    "OPENCODE_PORT" to port.toString(),
                    "OPENCODE_PASSWORD" to password,
                    "OPENCODE_DISABLE_FFF" to "1",
                    "OPENCODE_DISABLE_FILEWATCHER" to "1",
                    "OPENCODE_DISABLE_AUTOUPDATE" to "1",
                    "NO_PROXY" to "127.0.0.1,localhost,::1",
                    "no_proxy" to "127.0.0.1,localhost,::1",
                ) + libraryPath
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                val detail = error.message ?: "Couldn’t prepare the local engine."
                mutableState.value = LocalRuntimeClient.State(status = LocalRuntimeClient.State.Status.Failed, detail = detail)
                throw IOException(detail, error)
            }
            val log = File(context.filesDir, "runtime/opencode.log")
            log.parentFile?.mkdirs()
            if (log.length() > MAX_LOG_BYTES) log.delete()
            val command = if (stagedVersion != null) listOf(LINKER64, executable.path) else listOf(executable.path)
            val builder = ProcessBuilder(command)
                .directory(home)
                .redirectErrorStream(true)
                .redirectOutput(log)
            builder.environment().putAll(environment)
            val started = try {
                builder.start().also(process::set)
            } catch (error: Exception) {
                mutableState.value = LocalRuntimeClient.State(
                    status = LocalRuntimeClient.State.Status.Failed,
                    detail = error.message ?: "Couldn’t start the local engine.",
                )
                throw IOException(error.message ?: "Couldn’t start the local engine.", error)
            }
            val server = OpenCodeServer(
                url = "http://127.0.0.1:" + port,
                username = "opencode",
                password = password,
                name = "On this phone",
            )
            try {
                awaitHealthy(started, server)
                val version = serverVersion(server)
                if (version != expectedVersion) throw IOException("The local engine version doesn’t match the verified runtime.")
                mutableState.value = LocalRuntimeClient.State(
                    status = LocalRuntimeClient.State.Status.Healthy,
                    version = version,
                    server = server,
                )
                AppLog.app.info { "Local OpenCode ready (${android.os.Build.SUPPORTED_ABIS.firstOrNull()}, $version)" }
                server
            } catch (error: Exception) {
                stop()
                val detail = buildString {
                    append(error.message ?: "The local engine didn’t become ready.")
                    val tail = log.takeIf(File::exists)?.readText()?.takeLast(2_000)?.trim().orEmpty()
                    if (tail.isNotEmpty()) append("\n\n").append(tail)
                }
                mutableState.value = LocalRuntimeClient.State(
                    status = LocalRuntimeClient.State.Status.Failed,
                    detail = detail,
                )
                throw IOException(detail, error)
            }
        }
    }

    override suspend fun restart(): OpenCodeServer {
        mutableState.value = LocalRuntimeClient.State(status = LocalRuntimeClient.State.Status.Starting)
        stopProcess()
        return ensureStarted()
    }

    override fun stop() {
        if (process.get() == null) return
        mutableState.value = LocalRuntimeClient.State(status = LocalRuntimeClient.State.Status.Stopped)
        stopProcess()
    }

    override fun isLocal(server: OpenCodeServer): Boolean {
        if (server.username != "opencode") return false
        val uri = runCatching { java.net.URI(server.url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (host !in setOf("127.0.0.1", "localhost", "::1")) return false
        val current = mutableState.value.server?.url
        val savedPort = shared(LocalRuntimeKeys.port).value
        return current == server.url || server.name == "On this phone" || (savedPort > 0 && uri.port == savedPort)
    }

    private fun stopProcess() {
        val current = process.getAndSet(null) ?: return
        current.destroy()
        try {
            if (!current.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) current.destroyForcibly()
        } catch (_: InterruptedException) {
            current.destroyForcibly()
            Thread.currentThread().interrupt()
        }
    }

    private fun choosePort(): Int {
        val saved = shared(LocalRuntimeKeys.port).value
        if (saved in 1..65535 && canBind(saved)) return saved
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        shared(LocalRuntimeKeys.port).set(port)
        return port
    }

    private fun canBind(port: Int): Boolean = runCatching {
        java.net.ServerSocket(port, 1, java.net.InetAddress.getLoopbackAddress()).use { }
        true
    }.getOrDefault(false)

    private fun verifyBundledRuntime(executable: File): String {
        val manifest = context.assets.open(RUNTIME_MANIFEST).bufferedReader().use { it.readText() }
        val json = org.json.JSONObject(manifest)
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
            ?: throw IOException("This device does not have a compatible local OpenCode runtime.")
        val artifacts = json.getJSONArray("artifacts")
        val artifact = (0 until artifacts.length())
            .map { artifacts.getJSONObject(it) }
            .firstOrNull { it.getString("abi") == abi && it.getString("file") == EXECUTABLE }
            ?: throw IOException("The verified runtime catalog has no ${abi} engine.")
        if (executable.length() != artifact.getLong("size")) throw IOException("The local engine failed its size check.")
        val digest = MessageDigest.getInstance("SHA-256")
        executable.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != artifact.getString("sha256")) throw IOException("The local engine failed its integrity check.")
        return json.getString("version")
    }

    private fun writeConfig(directory: File) {
        val file = File(directory, "opencode.json")
        if (file.isFile) return
        file.writeText(
            """{
              "${'$'}schema": "https://opencode.ai/config.json",
              "autoupdate": false,
              "shell": "/system/bin/sh"
            }
            """.trimIndent(),
        )
    }

    private fun awaitHealthy(process: Process, server: OpenCodeServer) {
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        var lastError: Exception? = null
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) throw IOException("The local engine exited before it was ready (exit ${process.exitValue()}).")
            try {
                val connection = (URL("${server.url}/api/info").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 1_000
                    readTimeout = 1_000
                    setRequestProperty("Authorization", server.basicAuthorization)
                }
                try {
                    if (connection.responseCode == 200) return
                    lastError = IOException("Local engine health check returned HTTP ${connection.responseCode}.")
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                lastError = error
            }
            Thread.sleep(250)
        }
        throw IOException("The local engine didn’t become ready in time.", lastError)
    }

    private fun serverVersion(server: OpenCodeServer): String? = try {
        val connection = (URL("${server.url}/api/info").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 2_000
            readTimeout = 2_000
            setRequestProperty("Authorization", server.basicAuthorization)
        }
        try {
            if (connection.responseCode != 200) null
            else org.json.JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .optString("version").ifEmpty { null }
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    private fun newPassword(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private companion object {
        const val EXECUTABLE = "libopencode_server.so"
        const val LINKER64 = "/system/bin/linker64"
        const val RUNTIME_MANIFEST = "opencode-runtime.json"
        const val START_TIMEOUT_MS = 60_000L
        const val MAX_LOG_BYTES = 2_000_000L
    }
}
