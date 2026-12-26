package ai.opencode.server.group

import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.OpenCodeTransport
import ai.opencode.server.ServerLinkClient
import ai.opencode.server.clienttools.ClientToolResult
import ai.opencode.server.clienttools.JsonRpcID
import ai.opencode.server.model.OpenCodeModelRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

/** Tools an agent inside an AI Agent Group can call; models see them as `group_<rawValue>`. */
enum class GroupTool(
    val rawValue: String,
    val description: String,
    val readOnly: Boolean,
    val inputSchema: JsonObject,
) {
    say(
        rawValue = "say",
        description =
            "Post a message in the group chat so teammates and the user can read it, like a WhatsApp group. " +
                "Use simple, natural language matching the user's language, keep it short, and never paste raw logs or code dumps. " +
                "Set `to` to the teammate names who should respond (or [\"all\"]). Names in `to` or @mentions in `message` are woken; " +
                "everyone sees the bubble. Omit `to` when you only want to update the room without waking anyone.",
        readOnly = false,
        inputSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("message") {
                    put("type", "string")
                    put("description", "The chat message to post in the group.")
                }
                putJsonObject("to") {
                    put("type", "array")
                    putJsonObject("items") { put("type", "string") }
                    put(
                        "description",
                        "Names of group members who should read and respond to this message, or [\"all\"]. Empty means nobody is woken by routing.",
                    )
                }
            }
            putJsonArray("required") { add(JsonPrimitive("message")) }
        },
    ),

    request_agent(
        rawValue = "request_agent",
        description =
            "Ask for a new specialist agent to join the group when the current team lacks a needed skill. " +
                "Explain the concrete task only a new agent can do. Depending on group settings, the Supervisor or the user approves it.",
        readOnly = false,
        inputSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("role") {
                    put("type", "string")
                    put("description", "The role or specialty needed, e.g. \"QA Test Engineer\" or \"Android API Specialist\".")
                }
                putJsonObject("reason") {
                    put("type", "string")
                    put("description", "The specific problem or work this new agent is needed for, and why existing members cannot cover it.")
                }
                putJsonObject("name") {
                    put("type", "string")
                    put("description", "Optional suggested human first name for the new teammate.")
                }
            }
            putJsonArray("required") { add(JsonPrimitive("role")); add(JsonPrimitive("reason")) }
        },
    ),

    spawn_agent(
        rawValue = "spawn_agent",
        description =
            "Supervisor only: add a new AI agent to this group with a specific role and mission. " +
                "Starts small (2-4 members usually), gives each member a distinct responsibility and non-overlapping file ownership.",
        readOnly = false,
        inputSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("name") {
                    put("type", "string")
                    put("description", "Short human first name for the member (e.g. \"Ali\", \"Sana\"). Must not already be in the group.")
                }
                putJsonObject("role") {
                    put("type", "string")
                    put("description", "Role title, e.g. \"Android Developer\" or \"UI Designer\".")
                }
                putJsonObject("instructions") {
                    put("type", "string")
                    put(
                        "description",
                        "Detailed mission for this agent: responsibilities, what to build or check, file/folder ownership boundaries, and deliverables.",
                    )
                }
                putJsonObject("first_task") {
                    put("type", "string")
                    put("description", "The first concrete task this member should start right after joining.")
                }
                putJsonObject("model") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("id") { put("type", "string") }
                        putJsonObject("providerID") { put("type", "string") }
                        putJsonObject("variant") { put("type", "string") }
                    }
                    putJsonArray("required") { add(JsonPrimitive("id")); add(JsonPrimitive("providerID")) }
                    put("description", "Optional model override for this member; omit to use the group default model.")
                }
            }
            putJsonArray("required") {
                add(JsonPrimitive("name"))
                add(JsonPrimitive("role"))
                add(JsonPrimitive("instructions"))
            }
        },
    ),

    finish(
        rawValue = "finish",
        description =
            "Supervisor only: mark the group's current goal complete and deliver the final summary to the user. " +
                "Stops further autonomous member-to-member turns until the user sends another message.",
        readOnly = false,
        inputSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("summary") {
                    put("type", "string")
                    put("description", "Clear summary for the user of what was built or decided, and where the files are.")
                }
            }
            putJsonArray("required") { add(JsonPrimitive("summary")) }
        },
    ),

    members(
        rawValue = "members",
        description = "List the current members of this group with their roles and whether they are busy, idle, or waiting for approval.",
        readOnly = true,
        inputSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        },
    ),
    ;

    companion object {
        fun fromRawValue(raw: String): GroupTool? = entries.firstOrNull { it.rawValue == raw }
    }
}

/** The client MCP socket's identity for one group directory. Equal targets reuse one socket. */
class GroupToolsTarget(
    val server: OpenCodeServer,
    val directory: String,
    val tools: Set<GroupTool> = GroupTool.entries.toSet(),
    val serverName: String = GroupToolsProtocol.SERVER_NAME,
) {
    override fun equals(other: Any?): Boolean {
        if (other !is GroupToolsTarget) return false
        return directory == other.directory &&
            serverName == other.serverName &&
            tools == other.tools &&
            sameConnection(server, other.server)
    }

    override fun hashCode(): Int {
        var result = directory.hashCode()
        result = 31 * result + serverName.hashCode()
        result = 31 * result + tools.hashCode()
        return result
    }

    override fun toString(): String = "GroupToolsTarget(tools=${tools.map { it.rawValue }.sorted()})"

    companion object {
        fun sameConnection(lhs: OpenCodeServer, rhs: OpenCodeServer): Boolean =
            lhs.url == rhs.url && lhs.username == rhs.username && lhs.password == rhs.password && lhs.headers == rhs.headers
    }
}

/** One `tools/call` from an OpenCode session in the group, with raw JSON arguments and the verified caller session ID. */
data class GroupToolCall(
    val connection: UUID,
    val id: JsonRpcID,
    val tool: GroupTool,
    val sessionID: String? = null,
    val arguments: JsonObject = JsonObject(emptyMap()),
    val toolCallID: String? = null,
) {
    fun stringArg(key: String): String? =
        (arguments[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }

    fun stringListArg(key: String): List<String> {
        val array = arguments[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }
        }
    }

    fun modelArg(key: String): OpenCodeModelRef? {
        val obj = arguments[key] as? JsonObject ?: return null
        val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null } ?: return null
        val provider = (obj["providerID"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null } ?: return null
        val variant = (obj["variant"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }
        return OpenCodeModelRef(id = id, providerID = provider, variant = variant)
    }
}

sealed interface GroupToolsEvent {
    data class Attached(val connection: UUID) : GroupToolsEvent
    data class Call(val call: GroupToolCall) : GroupToolsEvent
    data class Closed(val connection: UUID, val reason: String) : GroupToolsEvent
    data class Unavailable(val connection: UUID, val status: Int) : GroupToolsEvent
}

object GroupToolsProtocol {
    const val PROTOCOL_VERSION = "2025-11-25"
    const val SERVER_NAME = "group"
    val PERMANENT_STATUSES: Set<Int> = setOf(404, 405, 501)
    const val SESSION_ID_META_KEY = "ai.opencode/sessionID"

    sealed interface Step {
        data class Send(val text: String) : Step
        data object Attached : Step
        data class Call(val call: GroupToolCall) : Step
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun handle(
        text: String,
        connection: UUID,
        offered: Set<GroupTool> = GroupTool.entries.toSet(),
        serverName: String = SERVER_NAME,
    ): Step? {
        val element = try { json.parseToJsonElement(text) } catch (_: Exception) { return null }
        val message = element as? JsonObject ?: return null
        val method = message["method"]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull } ?: return null
        val params = message["params"] as? JsonObject
        val id = JsonRpcID.of(message["id"])
        if (id == null) {
            return if (method == "notifications/initialized") Step.Attached else null
        }
        when (method) {
            "initialize" -> {
                val requestedVersion = (params?.get("protocolVersion") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val result = buildJsonObject {
                    put("protocolVersion", requestedVersion ?: PROTOCOL_VERSION)
                    putJsonObject("capabilities") { putJsonObject("tools") {} }
                    putJsonObject("serverInfo") {
                        put("name", serverName)
                        put("version", "1.0.0")
                    }
                }
                return Step.Send(encodeResult(id, result))
            }
            "ping" -> return Step.Send(encodeResult(id, JsonObject(emptyMap())))
            "tools/list" -> {
                val tools = buildJsonArray {
                    for (tool in GroupTool.entries) {
                        if (tool !in offered) continue
                        add(
                            buildJsonObject {
                                put("name", tool.rawValue)
                                put("description", tool.description)
                                put("inputSchema", tool.inputSchema)
                                putJsonObject("annotations") {
                                    put("readOnlyHint", tool.readOnly)
                                    put("destructiveHint", false)
                                    put("idempotentHint", tool.readOnly)
                                }
                            },
                        )
                    }
                }
                return Step.Send(encodeResult(id, buildJsonObject { put("tools", tools) }))
            }
            "tools/call" -> {
                val name = (params?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: ""
                val tool = GroupTool.fromRawValue(name)
                if (tool == null || tool !in offered) {
                    return Step.Send(encodeError(id, -32602, "Unknown tool: $name"))
                }
                val meta = params?.get("_meta") as? JsonObject
                val sessionID = (meta?.get(SESSION_ID_META_KEY) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val arguments = (params?.get("arguments") as? JsonObject) ?: JsonObject(emptyMap())
                val toolCallID = (arguments["tool_call_id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                return Step.Call(
                    GroupToolCall(
                        connection = connection,
                        id = id,
                        tool = tool,
                        sessionID = sessionID,
                        arguments = arguments,
                        toolCallID = toolCallID,
                    ),
                )
            }
            else -> return Step.Send(encodeError(id, -32601, "Method not found: $method"))
        }
    }

    fun reply(id: JsonRpcID, result: ClientToolResult): String {
        val content = buildJsonArray {
            for (item in result.content) {
                when (item) {
                    is ClientToolResult.Content.Text -> add(buildJsonObject {
                        put("type", "text")
                        put("text", item.text)
                    })
                    is ClientToolResult.Content.Jpeg -> add(buildJsonObject {
                        put("type", "image")
                        put("data", java.util.Base64.getEncoder().encodeToString(item.data))
                        put("mimeType", "image/jpeg")
                    })
                }
            }
        }
        return encodeResult(id, buildJsonObject {
            put("content", content)
            put("isError", result.isError)
        })
    }

    fun textResult(text: String, isError: Boolean = false): ClientToolResult =
        ClientToolResult(listOf(ClientToolResult.Content.Text(text)), isError = isError)

    fun request(target: GroupToolsTarget): Request? {
        val url = target.server.endpoint(
            "/api/experimental/client-mcp",
            listOf("location[directory]" to target.directory, "name" to target.serverName),
        ) ?: return null
        return target.server.authorize(Request.Builder().url(url)).build()
    }

    private fun encodeResult(id: JsonRpcID, result: JsonElement): String =
        JsonObject(mapOf("jsonrpc" to JsonPrimitive("2.0"), "id" to id.json, "result" to result)).toString()

    private fun encodeError(id: JsonRpcID, code: Int, message: String): String {
        val error = buildJsonObject {
            put("code", code)
            put("message", message)
        }
        return JsonObject(mapOf("jsonrpc" to JsonPrimitive("2.0"), "id" to id.json, "error" to error)).toString()
    }
}

/** Tracks open sockets and their unanswered calls so every tool call receives exactly one reply. */
class GroupToolsSockets {
    private val lock = Any()
    private val senders = mutableMapOf<UUID, (String) -> Boolean>()
    private val unanswered = mutableMapOf<UUID, MutableSet<JsonRpcID>>()

    fun add(connection: UUID, send: (String) -> Boolean) {
        synchronized(lock) { senders[connection] = send }
    }

    fun received(call: GroupToolCall) {
        synchronized(lock) {
            if (senders[call.connection] == null) return
            unanswered.getOrPut(call.connection) { mutableSetOf() }.add(call.id)
        }
    }

    fun reply(call: GroupToolCall, result: ClientToolResult): Boolean {
        val send: (String) -> Boolean
        synchronized(lock) {
            val removed = unanswered[call.connection]?.remove(call.id) == true
            val sender = senders[call.connection]
            if (!removed || sender == null) return false
            send = sender
        }
        return send(GroupToolsProtocol.reply(call.id, result))
    }

    fun close(connection: UUID, refusal: String) {
        val calls: Set<JsonRpcID>
        val send: (String) -> Boolean
        synchronized(lock) {
            calls = unanswered.remove(connection) ?: emptySet()
            send = senders.remove(connection) ?: return
        }
        for (id in calls) {
            send(GroupToolsProtocol.reply(id, GroupToolsProtocol.textResult(refusal, isError = true)))
        }
    }
}

/** Hosts the group's tools over `/api/experimental/client-mcp`; the reducer owns reconnecting. */
class GroupToolsClient(
    val connect: (GroupToolsTarget) -> Flow<GroupToolsEvent>,
    val reply: suspend (GroupToolCall, ClientToolResult) -> Boolean,
) {
    companion object Key : DependencyKey<GroupToolsClient> {
        override val liveValue: GroupToolsClient by lazy {
            val sockets = GroupToolsSockets()
            val transport = dependency(OpenCodeTransport)
            val client: OkHttpClient = transport.eventStream.newBuilder()
                .connectTimeout(60, TimeUnit.SECONDS)
                .pingInterval(KEEP_ALIVE_SECONDS, TimeUnit.SECONDS)
                .build()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            GroupToolsClient(
                connect = { target ->
                    val link = dependency(ServerLinkClient)
                    flow {
                        val routed = GroupToolsTarget(
                            server = link.route(target.server),
                            directory = target.directory,
                            tools = target.tools,
                            serverName = target.serverName,
                        )
                        emitAll(connectSocket(routed, client, sockets, scope))
                    }
                },
                reply = { call, result -> sockets.reply(call, result) },
            )
        }

        override val testValue: GroupToolsClient
            get() = GroupToolsClient(connect = { emptyFlow() }, reply = { _, _ -> false })

        private const val KEEP_ALIVE_SECONDS = 25L
    }
}

private fun connectSocket(
    target: GroupToolsTarget,
    client: OkHttpClient,
    sockets: GroupToolsSockets,
    scope: CoroutineScope,
): Flow<GroupToolsEvent> = callbackFlow {
    val id = UUID.randomUUID()
    val request = GroupToolsProtocol.request(target)
    if (request == null) {
        trySend(GroupToolsEvent.Closed(id, "invalid server address"))
        close()
        return@callbackFlow
    }
    val refusal = "The app disconnected before answering the group tool call."
    val finished = AtomicBoolean(false)
    fun finish(reason: String, unavailable: Int? = null) {
        if (!finished.compareAndSet(false, true)) return
        sockets.close(id, refusal)
        if (unavailable != null) trySend(GroupToolsEvent.Unavailable(id, unavailable))
        else trySend(GroupToolsEvent.Closed(id, reason))
        close()
    }
    val listener = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(webSocket, bytes.utf8())

        private fun handle(webSocket: WebSocket, text: String) {
            when (val step = GroupToolsProtocol.handle(text, id, target.tools, target.serverName)) {
                is GroupToolsProtocol.Step.Send -> webSocket.send(step.text)
                GroupToolsProtocol.Step.Attached -> trySend(GroupToolsEvent.Attached(id))
                is GroupToolsProtocol.Step.Call -> {
                    sockets.received(step.call)
                    trySend(GroupToolsEvent.Call(step.call))
                }
                null -> Unit
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE, null)
            finish("close code $code")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            finish("close code $code")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code
            if (status != null && status != 101) {
                val unavailable = if (status in GroupToolsProtocol.PERMANENT_STATUSES) status else null
                finish("HTTP $status", unavailable)
            } else {
                AppLog.network.notice { "group tools: socket failed (${t.javaClass.simpleName})" }
                finish(t.javaClass.simpleName)
            }
        }
    }
    val socket = client.newWebSocket(request, listener)
    sockets.add(id) { text -> socket.send(text) }
    AppLog.network.info { "group tools: socket opening" }
    awaitClose {
        scope.launch {
            delay(250.milliseconds)
            sockets.close(id, refusal)
            socket.close(NORMAL_CLOSURE, null)
        }
    }
}

private const val NORMAL_CLOSURE = 1000
