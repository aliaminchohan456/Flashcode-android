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

/**
 * Persists SAF tree grants and mirrors their readable files into an app-private workspace so the
 * native runtime can work with a scoped folder without all-files access. Writes stay in the mirror;
 * the system file picker remains the source of truth.
 */
class SafFolderBridge {
    companion object Key : DependencyKey<SafFolderBridge> {
        override val liveValue: SafFolderBridge = SafFolderBridge()
        override val testValue: SafFolderBridge = SafFolderBridge()
    }

    fun granted(): Set<String> = shared(ServerSharedKeys.safGrantedUris).value

    fun label(uri: String): String = runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(uri))?.substringAfter(':') ?: uri
    }.getOrDefault(uri)

    fun mirrorDir(context: android.content.Context, uri: String): File =
        File(File(context.filesDir, "runtime/home/workspaces"), "saf-" + uri.hashCode())

    fun import(context: android.content.Context, uriString: String): Result<String> = runCatching {
        val uri = Uri.parse(uriString)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        val tree = DocumentFile.fromTreeUri(context, uri) ?: error("The folder grant could not be read")
        val target = mirrorDir(context, uriString)
        target.mkdirs()
        copyTree(context, tree, target)
        shared(ServerSharedKeys.safGrantedUris).set(granted() + uriString)
        AppLog.app.info { "SAF folder mirrored: files=${target.walkTopDown().count { it.isFile }}" }
        uriString
    }

    fun remove(context: android.content.Context, uriString: String) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(uriString), flags) }
        mirrorDir(context, uriString).deleteRecursively()
        shared(ServerSharedKeys.safGrantedUris).set(granted() - uriString)
    }

    private fun copyTree(context: android.content.Context, source: DocumentFile, target: File) {
        for (child in source.listFiles()) {
            val name = child.name ?: continue
            val dest = File(target, name)
            if (child.isDirectory) {
                dest.mkdirs()
                copyTree(context, child, dest)
            } else if (child.isFile) {
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }
}
