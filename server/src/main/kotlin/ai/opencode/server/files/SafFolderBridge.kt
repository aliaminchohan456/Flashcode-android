package ai.opencode.server.files

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.sharing.shared
import ai.opencode.server.ServerSharedKeys
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.util.UUID

/**
 * Persists SAF tree grants and mirrors their readable files into an app-private workspace so the
 * native runtime can work with a scoped folder without all-files access. The mirror is a snapshot:
 * changes made by the agent stay in the mirror and do not write back through SAF.
 */
class SafFolderBridge {
    companion object Key : DependencyKey<SafFolderBridge> {
        override val liveValue: SafFolderBridge = SafFolderBridge()
        override val testValue: SafFolderBridge = SafFolderBridge()

        private const val MAX_FILES = 20_000
        private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
        private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
        private const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }

    fun granted(): Set<String> = shared(ServerSharedKeys.safGrantedUris).value

    fun label(uri: String): String = runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(uri))?.substringAfter(':') ?: uri
    }.getOrDefault(uri)

    fun mirrorDir(context: android.content.Context, uri: String): File =
        File(File(context.filesDir, "runtime/home/workspaces"), "saf-" + uri.hashCode())

    fun import(context: android.content.Context, uriString: String): Result<String> = runCatching {
        val uri = Uri.parse(uriString)
        persistGrant(context, uri)
        val tree = DocumentFile.fromTreeUri(context, uri) ?: error("The folder grant could not be read")
        val target = mirrorDir(context, uriString)
        val staging = File(target.parentFile, target.name + ".new-" + UUID.randomUUID())
        val backup = File(target.parentFile, target.name + ".old-" + UUID.randomUUID())
        val budget = Budget()
        staging.mkdirs()
        try {
            copyTree(context, tree, staging.canonicalFile, budget, depth = 0)
            if (target.exists() && !target.renameTo(backup)) error("Couldn’t replace the previous folder mirror")
            if (!staging.renameTo(target)) {
                if (backup.exists()) backup.renameTo(target)
                error("Couldn’t finish mirroring the folder")
            }
            backup.deleteRecursively()
        } catch (error: Throwable) {
            staging.deleteRecursively()
            if (backup.exists() && !target.exists()) backup.renameTo(target)
            throw error
        }
        shared(ServerSharedKeys.safGrantedUris).set(granted() + uriString)
        AppLog.app.info { "SAF folder mirrored: files=" + budget.files + ", bytes=" + budget.bytes }
        uriString
    }

    fun remove(context: android.content.Context, uriString: String) {
        val uri = Uri.parse(uriString)
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, READ or WRITE) }
            .recoverCatching { context.contentResolver.releasePersistableUriPermission(uri, READ) }
        mirrorDir(context, uriString).deleteRecursively()
        shared(ServerSharedKeys.safGrantedUris).set(granted() - uriString)
    }

    private fun persistGrant(context: android.content.Context, uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, READ or WRITE) }
            .recoverCatching { context.contentResolver.takePersistableUriPermission(uri, READ) }
            .getOrThrow()
    }

    private fun copyTree(
        context: android.content.Context,
        source: DocumentFile,
        target: File,
        budget: Budget,
        depth: Int,
    ) {
        require(depth <= 64) { "The folder is nested too deeply" }
        for (child in source.listFiles()) {
            val name = child.name?.takeIf(::isSafeMirrorName) ?: continue
            val dest = File(target, name).canonicalFile
            require(dest.parentFile == target) { "The folder has an unsafe file name" }
            if (child.isDirectory) {
                dest.mkdirs()
                copyTree(context, child, dest, budget, depth + 1)
            } else if (child.isFile) {
                budget.files += 1
                require(budget.files <= MAX_FILES) { "The folder has too many files to mirror" }
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    dest.outputStream().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            budget.bytes += read
                            require(budget.bytes <= MAX_BYTES) { "The folder is too large to mirror" }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    private class Budget {
        var files = 0
        var bytes = 0L
    }
}

internal fun isSafeMirrorName(name: String): Boolean =
    name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == '\u0000' }
