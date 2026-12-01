package ai.opencode.server.model

/** A file change a write/edit/delete tool reports, with a bounded line diff for the transcript. */
data class AgentFileChange(
    val path: String,
    val action: Action,
    val oldText: String?,
    val newText: String?,
    val added: Int,
    val removed: Int,
    val patch: String?,
) {
    enum class Action { Created, Deleted, Edited }
}

/** Extracted from a tool call's input: only write/edit/delete tools produce a change card. */
val OpenCodeToolCall.fileChanges: List<AgentFileChange>
    get() = computedFileChanges()

/**
 * Stores [computedFileChanges] when input is an object.
 * A streaming string has no object yet, so the card stays empty until the call is stored.
 */
fun OpenCodeToolCall.withStoredFileChanges(): OpenCodeToolCall {
    if (input.obj == null) return this
    val changes = computedFileChanges().takeIf { it.isNotEmpty() }
    return if (storedFileChanges == changes) this else copy(storedFileChanges = changes)
}

private fun OpenCodeToolCall.computedFileChanges(): List<AgentFileChange> {
    if (isShell) return emptyList()
    val path = inputPath ?: return emptyList()
    val values = input.obj ?: return emptyList()
    fun text(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        values[key]?.string?.trimmedWhitespace()?.nonEmpty
    }
    val old = text("oldString", "oldText", "old")
    val updated = text("newString", "newText", "content", "new")
    val writing = name.contains("write", ignoreCase = true) || name.contains("create", ignoreCase = true)
    val deleting = name.contains("delete", ignoreCase = true) || values["action"]?.string == "delete"
    val editing = name.contains("edit", ignoreCase = true) || name.contains("patch", ignoreCase = true) || old != null || updated != null
    if (!writing && !deleting && !editing) return emptyList()
    val action = when {
        deleting -> AgentFileChange.Action.Deleted
        writing && old == null -> AgentFileChange.Action.Created
        else -> AgentFileChange.Action.Edited
    }
    val before = old?.takeIf { it.isNotEmpty() }
    val after = updated?.takeIf { it.isNotEmpty() }
    val patch = if (before != null || after != null) agentFileDiff(path, before, after) else null
    fun stat(key: String): Int? = (values[key] as? OpenCodeJSONValue.Number)?.value?.toInt()
    val adds = stat("additions") ?: stat("added") ?: patch?.let { countPatchLines(it, '+') } ?: 0
    val removes = stat("deletions") ?: stat("removed") ?: patch?.let { countPatchLines(it, '-') } ?: 0
    return listOf(AgentFileChange(path, action, before, after, adds, removes, patch))
}

private fun countPatchLines(diff: String, marker: Char): Int =
    diff.lineSequence().count { it.startsWith(marker) && !it.startsWith(marker.toString() + marker) }

private const val PATCH_BODY_LINES = 24

/** How far a mismatch may look for the next shared line before it emits one side and moves on. */
private const val PATCH_LOOKAHEAD = 64

/**
 * A line diff that stops after [PATCH_BODY_LINES] body lines.
 * It keeps the line lists only: no (n+1) by (m+1) table. On a tie, a deletion wins.
 */
internal fun agentFileDiff(path: String, before: String?, after: String?): String? {
    val oldLines = before?.lines()?.filter { it.isNotEmpty() } ?: emptyList()
    val newLines = after?.lines()?.filter { it.isNotEmpty() } ?: emptyList()
    if (oldLines.isEmpty() && newLines.isEmpty()) return null
    val body = ArrayList<String>(PATCH_BODY_LINES)
    var i = 0
    var j = 0
    while (body.size < PATCH_BODY_LINES && (i < oldLines.size || j < newLines.size)) {
        if (i < oldLines.size && j < newLines.size && oldLines[i] == newLines[j]) {
            body += " " + oldLines[i]
            i++
            j++
            continue
        }
        val deleteIn = matchAhead(oldLines, i, newLines.getOrNull(j))
        val insertIn = matchAhead(newLines, j, oldLines.getOrNull(i))
        val delete = i < oldLines.size && (j >= newLines.size || insertIn == null || (deleteIn != null && deleteIn <= insertIn))
        if (delete) {
            body += "-" + oldLines[i]
            i++
        } else {
            body += "+" + newLines[j]
            j++
        }
    }
    val cleanPath = path.trimStart('/')
    return "--- a/" + cleanPath + "\n+++ b/" + cleanPath + "\n" + body.joinToString("\n")
}

/** Steps from [start] until [lines] matches [target], or null inside the fixed window. */
private fun matchAhead(lines: List<String>, start: Int, target: String?): Int? {
    if (target == null || start >= lines.size) return null
    val last = minOf(lines.size, start + 1 + PATCH_LOOKAHEAD)
    for (index in (start + 1) until last) {
        if (lines[index] == target) return index - start
    }
    return null
}
