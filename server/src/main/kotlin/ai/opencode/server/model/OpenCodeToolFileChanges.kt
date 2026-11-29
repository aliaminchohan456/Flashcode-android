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
    get() {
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

/** A bounded unified diff from before/after text; a real LCS so unchanged lines stay context. */
private fun agentFileDiff(path: String, before: String?, after: String?): String? {
    val oldLines = before?.lines()?.filter { it.isNotEmpty() } ?: emptyList()
    val newLines = after?.lines()?.filter { it.isNotEmpty() } ?: emptyList()
    if (oldLines.isEmpty() && newLines.isEmpty()) return null
    val table = Array(oldLines.size + 1) { IntArray(newLines.size + 1) }
    for (i in oldLines.indices) for (j in newLines.indices) {
        table[i + 1][j + 1] = if (oldLines[i] == newLines[j]) table[i][j] + 1
        else maxOf(table[i][j + 1], table[i + 1][j])
    }
    val ops = mutableListOf<Pair<Char, String>>()
    var i = oldLines.size
    var j = newLines.size
    while (i > 0 || j > 0) {
        when {
            i > 0 && j > 0 && oldLines[i - 1] == newLines[j - 1] -> {
                ops += ' ' to oldLines[i - 1]; i--; j--
            }
            j > 0 && (i == 0 || table[i][j - 1] > table[i - 1][j]) -> {
                ops += '+' to newLines[j - 1]; j--
            }
            else -> { ops += '-' to oldLines[i - 1]; i-- }
        }
    }
    val cleanPath = path.trimStart('/')
    val body = ops.asReversed().take(24).joinToString("\n") { (marker, line) -> marker.toString() + line }
    return "--- a/" + cleanPath + "\n+++ b/" + cleanPath + "\n" + body
}
