package ai.opencode.feature.session

import ai.opencode.core.log.AppLog
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.cancellable
import ai.opencode.core.strings.localized
import ai.opencode.feature.session.SessionFeature.Action
import ai.opencode.feature.session.SessionFeature.CancelID
import ai.opencode.feature.session.SessionFeature.State
import ai.opencode.server.OpenCodeClient
import ai.opencode.server.OpenCodeClientError
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.model.OpenCodeGeneration
import ai.opencode.server.model.OpenCodeSession
import ai.opencode.server.model.OpenCodeToolCall
import ai.opencode.server.model.OpenCodeTranscriptItem
import kotlinx.coroutines.CancellationException
import kotlin.time.Duration.Companion.seconds

/** One plain-language update Simply wrote from the main session's context. */
data class SimplyUpdate(val id: String, val text: String)

/** A session's Simply observer: updates accumulate even while its page is closed. */
data class SimplyState(
    val isOpen: Boolean = false,
    val started: Boolean = false,
    val isUpdating: Boolean = false,
    val updates: List<SimplyUpdate> = emptyList(),
    val unread: Int = 0,
    val failure: String? = null,
    val generation: Int = 0,
    val lastSignature: String? = null,
)

internal const val simplyIntervalSeconds = 30L

internal fun SessionFeature.reduceSimply(state: State, action: Action): Reduced<State, Action>? = when (action) {
    Action.SimplyTapped -> {
        val session = state.session
        if (session == null || state.isSubagentSession) {
            Reduced(state)
        } else {
            val current = state.simply
            val opening = state.copy(simply = current.copy(isOpen = true, unread = 0, failure = null))
            if (current.started) {
                Reduced(opening)
            } else {
                val generation = current.generation + 1
                val prepared = opening.copy(simply = opening.simply.copy(started = true, generation = generation))
                startSimplyUpdate(prepared, session)
            }
        }
    }

    Action.SimplyClosed -> {
        if (!state.simply.isOpen) Reduced(state) else Reduced(state.copy(simply = state.simply.copy(isOpen = false)))
    }

    Action.SimplyRetryTapped -> {
        val session = state.session
        if (session == null || state.isSubagentSession || state.simply.isUpdating) {
            Reduced(state)
        } else {
            startSimplyUpdate(state.copy(simply = state.simply.copy(failure = null)), session)
        }
    }

    Action.SimplyWake -> simplyUpdateIfDue(state)

    is Action.SimplyTick -> {
        val simply = state.simply
        if (!simply.started || simply.generation != action.generation) Reduced(state) else simplyUpdateIfDue(state)
    }

    is Action.SimplyUpdated -> {
        val simply = state.simply
        if (action.sessionID != state.session?.id || action.generation != simply.generation) {
            Reduced(state)
        } else {
            action.result.fold(
                onSuccess = { raw ->
                    val text = raw.trim()
                    if (text.isEmpty()) {
                        failedSimply(state, "Empty update")
                    } else {
                        val update = SimplyUpdate(uuid.next().toString(), text)
                        Reduced(
                            state.copy(
                                simply = simply.copy(
                                    updates = (simply.updates + update).takeLast(100),
                                    isUpdating = false,
                                    failure = null,
                                    unread = if (simply.isOpen) simply.unread else simply.unread + 1,
                                    lastSignature = action.signature,
                                ),
                            ),
                        )
                    }
                },
                onFailure = { error -> failedSimply(state, error.message ?: "Simply couldn’t update") },
            )
        }
    }

    else -> null
}

private fun failedSimply(state: State, reason: String): Reduced<State, Action> {
    val text = localized(ai.opencode.feature.session.R.string.session_simply_failed, reason.take(240))
    return Reduced(state.copy(simply = state.simply.copy(isUpdating = false, failure = text)))
}

/** One update at a time; while the session runs, periodic ticks report progress; idle sessions stay silent. */
private fun SessionFeature.simplyUpdateIfDue(state: State): Reduced<State, Action> {
    val simply = state.simply
    if (!simply.started || simply.isUpdating) return Reduced(state)
    val busy = state.isBusy || state.hasBackgroundWork
    val changed = simplySignature(state) != simply.lastSignature
    val foreground = state.isSceneActive && !state.isBackgrounded && !state.isPollingPaused
    if (!foreground || (!busy && !changed)) return Reduced(state)
    return state.session?.let { startSimplyUpdate(state, it) } ?: Reduced(state)
}

private fun SessionFeature.startSimplyUpdate(state: State, session: OpenCodeSession): Reduced<State, Action> {
    if (state.simply.isUpdating) return Reduced(state)
    val signature = simplySignature(state)
    val next = state.copy(
        simply = state.simply.copy(isUpdating = true, failure = null, lastSignature = signature),
    )
    return Reduced(next, simplyUpdateEffect(next, session, signature))
}

private fun SessionFeature.simplyUpdateEffect(state: State, session: OpenCodeSession, signature: String): Effect<Action> {
    val server = state.server
    val client = openCodeClient
    val generation = state.simply.generation
    val previous = state.simply.updates.takeLast(3).map { it.text }
    val firstUpdate = previous.isEmpty()
    val historyWindow = if (firstUpdate) 80 else 30
    return Effect.run<Action> { send ->
        val result: Result<String> = try {
            val recent = client.transcript(server, session.id, historyWindow)
            val prompt = simplyPrompt(simplyDigest(recent, includeEarlierRequests = firstUpdate), previous)
            // No model override: the server resolves the session's own selected model and agent for this transient call.
            Result.success(client.generate(server, session.id, OpenCodeGeneration(text = prompt)))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: OpenCodeClientError) {
            AppLog.network.notice { "Simply update failed status=${error.statusCode ?: 0}" }
            Result.failure(error)
        } catch (error: Exception) {
            AppLog.network.notice { "Simply update failed before a reply arrived" }
            Result.failure(error)
        }
        send(Action.SimplyUpdated(session.id, generation, signature, result))
    }.cancellable(CancelID.SimplyUpdate, cancelInFlight = true)
}

/** What changed or arrived recently, stable enough to tell a final update from a repeated idle tick. */
internal fun simplySignature(state: State): String {
    val tail = state.items.takeLast(4).joinToString("|") { item ->
        when (item) {
            is OpenCodeTranscriptItem.UserText -> "${item.id}:${item.text.length}"
            is OpenCodeTranscriptItem.AssistantMarkdown -> "${item.id}:${item.text.length}"
            is OpenCodeTranscriptItem.Reasoning -> "${item.id}:${item.text.length}"
            is OpenCodeTranscriptItem.Tool -> "${item.id}:${item.call.status}:${item.call.output.sumOf { it.length }}:${item.call.error?.length ?: 0}"
            is OpenCodeTranscriptItem.Notice -> "${item.id}:${item.text.length}:${item.isError}"
            is OpenCodeTranscriptItem.RunError -> "${item.id}:${item.error.message.length}"
            else -> item.id
        }
    }
    // A run starting or settling is itself worth a final update even when the transcript text is unchanged.
    return "${state.isBusy}|${state.hasBackgroundWork}|${state.items.size}|$tail"
}

private fun clipped(text: String, limit: Int): String {
    val trimmed = text.trim()
    return if (trimmed.length <= limit) trimmed else trimmed.take(limit).trimEnd() + "…"
}

private fun simplyDigestLine(item: OpenCodeTranscriptItem): String? = when (item) {
    is OpenCodeTranscriptItem.UserText -> "User: ${clipped(item.text, 1_200)}"
    is OpenCodeTranscriptItem.AssistantMarkdown -> "Assistant: ${clipped(item.text, 1_400)}"
    is OpenCodeTranscriptItem.Reasoning -> "Assistant's private thinking: ${clipped(item.text, 1_000)}"
    is OpenCodeTranscriptItem.Tool -> {
        val call = item.call
        val output = call.output.joinToString("\n").trim()
        buildString {
            append("Tool ${call.displayName} (${call.status.name.lowercase()})")
            call.subtitle?.takeIf { it.isNotBlank() }?.let { append(": ${clipped(it, 180)}") }
            if (call.isShell) call.input.obj?.get("command")?.string?.let { append(" — command: ${clipped(it, 220)}") }
            call.error?.let { append(" — error: ${clipped(it, 260)}") }
            if (output.isNotEmpty()) append(" — result: ${clipped(output, 520)}")
        }
    }
    is OpenCodeTranscriptItem.Notice -> "Notice: ${clipped(item.text, 280)}"
    is OpenCodeTranscriptItem.RunError -> "Run error: ${clipped(item.error.message, 320)}"
    else -> null
}

internal fun simplyDigest(items: List<OpenCodeTranscriptItem>, includeEarlierRequests: Boolean = false): String {
    val recent = items.takeLast(24)
    val lines = recent.mapNotNull(::simplyDigestLine)
    val recentIDs = recent.mapTo(HashSet()) { it.id }
    val earlier = if (includeEarlierRequests) {
        items.asSequence()
            .filter { it.id !in recentIDs && it is OpenCodeTranscriptItem.UserText }
            .map { it as OpenCodeTranscriptItem.UserText }
            .toList()
            .takeLast(8)
    } else {
        emptyList()
    }
    val digest = buildString {
        if (earlier.isNotEmpty()) {
            appendLine("Earlier user requests found in this session window (oldest first; use them to see the user's goal):")
            earlier.forEach { appendLine("- ${clipped(it.text, 420)}") }
            appendLine()
        }
        append(lines.joinToString("\n\n"))
    }
    return if (digest.length <= 9_000) digest else digest.takeLast(9_000)
}

internal fun simplyPrompt(digest: String, previous: List<String>): String = buildString {
    appendLine("You are Simply, a separate quiet observer of this OpenCode session. Your only job is to explain to the user, in simple everyday words, what is happening or what has happened in this session.")
    appendLine("Do not edit files, run tools, give commands, or ask the user to do anything. Reply with only one short update (2 to 5 short sentences, or a few tiny bullets).")
    appendLine("Language: write ONLY in the SAME language and the SAME script as the user's own messages in this session. For example, if the user wrote Hinglish or Roman Urdu, reply in Hinglish/Roman Urdu; if they wrote English, reply in English. Never switch to another language or mix in characters from other scripts just because this instruction is in English.")
    if (previous.isEmpty()) {
        appendLine("This is the first Simply update for this session, which may already be very long and old (and may still be running). Do not retell every step or start from the very beginning. From the session context and the details below, explain: (1) what the user asked for or is trying to get done, (2) what has clearly been completed so far, and (3) what is happening right now — or, if the session is idle, the final outcome or where it stopped. Be honest when older history is unavailable; summarize what you can see instead of guessing.")
    } else {
        appendLine("Previous Simply updates are listed below. Do not repeat them: explain only what is new, changed, finished, or still in progress now. If work is still running and nothing changed, reassure briefly in plain words what it is working on.")
        appendLine()
        appendLine("Previous Simply updates:")
        previous.forEach { appendLine("- ${clipped(it, 900)}") }
    }
    appendLine()
    appendLine("Latest session details (includes the user's messages, assistant mindset, tool calls and results):")
    append(digest.ifBlank { "(No transcript details were returned; use the conversation context you already have.)" })
}
