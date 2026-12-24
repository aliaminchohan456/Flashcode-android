package ai.opencode.server.live

import ai.opencode.core.strings.localized
import ai.opencode.server.OpenCodeClientError
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.R
import ai.opencode.server.internal.list
import ai.opencode.server.internal.obj
import ai.opencode.server.internal.req
import ai.opencode.server.internal.percentEncodePath
import ai.opencode.server.model.AgentFileReference
import ai.opencode.server.model.OpenCodeAccount
import ai.opencode.server.model.OpenCodeAgentMention
import ai.opencode.server.model.OpenCodeAutocompleteAgent
import ai.opencode.server.model.OpenCodeAutocompleteCommand
import ai.opencode.server.model.OpenCodeAutocompleteFile
import ai.opencode.server.model.OpenCodeAutocompleteMentions
import ai.opencode.server.model.OpenCodeAutocompleteSkill
import ai.opencode.server.internal.WireJson
import ai.opencode.server.model.OpenCodeCustomProvider
import ai.opencode.server.model.OpenCodeMCPConfig
import ai.opencode.server.model.OpenCodeDelivery
import ai.opencode.server.model.OpenCodeIntegration
import ai.opencode.server.model.OpenCodeMCPServer
import ai.opencode.server.model.OpenCodeModelCatalog
import ai.opencode.server.model.OpenCodeModelRef
import ai.opencode.server.model.OpenCodeOAuthAttempt
import ai.opencode.server.model.OpenCodeOAuthStatus
import ai.opencode.server.model.OpenCodeServerCapabilities
import ai.opencode.server.model.OpenCodeSkillMention
import ai.opencode.server.retry.RequestIdempotency
import ai.opencode.server.retry.RetryPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.text.Collator
import java.util.Locale
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import ai.opencode.server.model.OpenCodeCommandStatus
import ai.opencode.server.model.OpenCodeFormAnswer

// Composer autocomplete.

internal suspend fun requestSkills(server: OpenCodeServer, directory: String?): List<OpenCodeAutocompleteSkill> =
    request<DataPayload<List<OpenCodeAutocompleteSkill>>>("/api/skill", query = locationQuery(directory), timeout = 20.seconds, server = server).data

internal suspend fun requestAgents(server: OpenCodeServer, directory: String?): List<OpenCodeAutocompleteAgent> =
    request<DataPayload<List<OpenCodeAutocompleteAgent>>>("/api/agent", query = locationQuery(directory), timeout = 20.seconds, server = server)
        .data.filter { !it.hidden && it.mode != "primary" }

internal suspend fun requestPrimaryAgents(server: OpenCodeServer, directory: String?): List<OpenCodeAutocompleteAgent> =
    OpenCodeAutocompleteAgent.choosable(
        request<DataPayload<List<OpenCodeAutocompleteAgent>>>("/api/agent", query = locationQuery(directory), timeout = 20.seconds, server = server).data,
    )

@Serializable private data class AgentBody(val agent: String)
@Serializable private data class ModelBody(val model: OpenCodeModelRef)

internal suspend fun requestSwitchAgent(server: OpenCodeServer, sessionID: String, agent: String) {
    perform(
        "/api/session/$sessionID/agent", method = "POST", body = encodedBody(AgentBody(agent)),
        idempotency = RequestIdempotency.Idempotent, server = server,
    )
}

internal suspend fun requestCommands(server: OpenCodeServer, directory: String?): List<OpenCodeAutocompleteCommand> =
    request<DataPayload<List<OpenCodeAutocompleteCommand>>>("/api/command", query = locationQuery(directory), timeout = 20.seconds, server = server).data

internal suspend fun requestFindFiles(
    server: OpenCodeServer,
    directory: String,
    query: String,
    limit: Int,
    filesOnly: Boolean,
): List<OpenCodeAutocompleteFile> {
    val items = locationQuery(directory) + buildList {
        add("query" to query)
        if (filesOnly) add("type" to "file")
        add("limit" to limit.toString())
    }
    val response = perform("/api/fs/find", query = items, timeout = 15.seconds, server = server)
    val entries = decoded(response.data) { it.obj().req("data") { d -> d.list(::decodeFindEntry) } }
    val windows = AgentFileReference.isWindowsAbsolute(directory)
    val base = directory.removeSuffix("/")
    return entries.map { entry ->
        val path = if (windows) entry.replace('\\', '/') else entry
        val relative = path.removePrefix("/")
        val absolute = if (path.startsWith("/")) path else "$base/$relative"
        OpenCodeAutocompleteFile(relativePath = relative, absolutePath = absolute, directory = directory)
    }
}

@Serializable
private data class CommandBody(
    val name: String,
    val text: String,
    val files: List<PromptBody.File>? = null,
    val agents: List<OpenCodeAgentMention>? = null,
    val skills: List<OpenCodeSkillMention>? = null,
    val delivery: String? = null,
)

internal suspend fun requestSendCommand(
    server: OpenCodeServer,
    sessionID: String,
    name: String,
    text: String,
    mentions: OpenCodeAutocompleteMentions,
    delivery: OpenCodeDelivery,
) {
    val mentionFiles = mentions.files.map { PromptBody.File(it.uri, it.name, it.description, it.mention) }
    val body = encodedBody(
        CommandBody(
            name = name,
            text = text,
            files = mentionFiles.ifEmpty { null },
            agents = mentions.agents.ifEmpty { null },
            skills = mentions.skills.ifEmpty { null },
            delivery = delivery.rawValue,
        ),
        "command",
    )
    perform(
        "/api/session/$sessionID/command", method = "POST", body = body, timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe, retry = RetryPolicy.send, server = server,
    )
}

internal suspend fun requestModelCatalog(server: OpenCodeServer, directory: String?): OpenCodeModelCatalog {
    // Catalogs are directory-sensitive and large: share decoded results between features.
    val key = "${server.persistenceID}|${directory ?: ""}"
    OpenCodeReadCache.shared.modelCatalog(key)?.let { return it }
    // V2 ignores a bare `directory`; one catalog per opened session keeps the location set bounded.
    val query = locationQuery(directory)
    val catalog = coroutineScope {
        // Older V2 servers do not expose the default-model route; keep the catalog usable there.
        val defaultPayload = async {
            try {
                request<DataPayload<ModelInfoPayload?>>("/api/model/default", query = query, timeout = LOCATION_BOOT_TIMEOUT, server = server)
            } catch (_: OpenCodeClientError) { null }
        }
        val providers = async {
            try {
                request<DataPayload<List<ProviderInfoPayload>>>(
                    "/api/provider", query = query, timeout = LOCATION_BOOT_TIMEOUT, retry = RetryPolicy.once, server = server,
                ).data.associate { it.id to it.displayName }
            } catch (_: OpenCodeClientError) { emptyMap() }
        }
        val payload = request<DataPayload<List<ModelInfoPayload>>>("/api/model", query = query, timeout = LOCATION_BOOT_TIMEOUT, server = server)
        val active = payload.data.filter { it.enabled && it.status == "active" }
        var version = OpenCodeReadCache.shared.serverVersion(server.persistenceID)
        if (version == null && active.any { it.capabilities?.input?.contains("audio") == true }) {
            try {
                version = request<ServerInfoPayload>("/api/info", timeout = 3.seconds, retry = RetryPolicy.once, server = server).version
                OpenCodeReadCache.shared.storeServerVersion(version, server.persistenceID)
            } catch (_: OpenCodeClientError) { /* Unknown server: use text. */ }
        }
        val names = providers.await()
        OpenCodeModelCatalog(active.map { it.model(version, names) }, defaultPayload.await()?.data?.model(version, names))
    }
    OpenCodeReadCache.shared.storeModelCatalog(catalog, key)
    return catalog
}

internal suspend fun requestSwitchModel(server: OpenCodeServer, sessionID: String, model: OpenCodeModelRef) {
    perform(
        "/api/session/$sessionID/model", method = "POST", body = encodedBody(ModelBody(model)),
        idempotency = RequestIdempotency.Idempotent, server = server,
    )
}

// Capabilities.

internal fun pathComponent(value: String): String = percentEncodePath(value, keepSlash = false)

@Serializable private data class KeyBody(val key: String, val answer: OpenCodeFormAnswer? = null)
@Serializable private data class MethodBody(val methodID: String, val answer: OpenCodeFormAnswer? = null)
@Serializable private data class CodeBody(val code: String)
@Serializable private data class LabelBody(val label: String)

/**
 * The providers the server can connect (`GET /api/integration`). MCP servers' own integrations are
 * left out: Server Details has those. No `location`, so this never fans out across directories.
 */
internal suspend fun requestIntegrations(server: OpenCodeServer): List<OpenCodeIntegration> {
    val payload = request<LocatedPayload<List<IntegrationPayload>>>("/api/integration", timeout = 20.seconds, server = server)
    val integrations = mutableListOf<OpenCodeIntegration>()
    for (integration in payload.data) {
        if (integration.metadata?.get("source") == JsonPrimitive("mcp")) continue
        integrations += integration.integration()
    }
    val collator = standardCollator()
    return integrations.sortedWith { a, b -> naturalCompare(a.name, b.name, collator) }
}

/** Key methods last, as the desktop app lists them. An `env` method isn't a way to connect. */
internal fun IntegrationPayload.integration(): OpenCodeIntegration {
    val others = mutableListOf<OpenCodeIntegration.Method>()
    val keys = mutableListOf<OpenCodeIntegration.Method>()
    for (method in methods) {
        val form = method.form.orEmpty()
        if (method.type == "key") {
            keys += OpenCodeIntegration.Method.Key(method.label, form)
            continue
        }
        val methodID = method.id ?: continue
        val label = method.label ?: continue
        when (method.type) {
            "oauth" -> others += OpenCodeIntegration.Method.OAuth(methodID, label, form)
            "external" -> others += OpenCodeIntegration.Method.External(methodID, label, form)
            "command" -> others += OpenCodeIntegration.Method.Command(methodID, label, method.command.orEmpty())
        }
    }
    return OpenCodeIntegration(id, name, others + keys, accounts())
}

/** A form that asked nothing sends no `answer`. */
private fun OpenCodeFormAnswer.orNull(): OpenCodeFormAnswer? = if (isEmpty()) null else this
/** Saves an API key (`POST /api/integration/{id}/connect/key`). Never repeated once sent, so a lost response can't save it twice. */
internal suspend fun requestConnectIntegrationKey(server: OpenCodeServer, integrationID: String, key: String, answer: OpenCodeFormAnswer) {
    perform(
        "/api/integration/${pathComponent(integrationID)}/connect/key",
        method = "POST",
        body = encodedBody(KeyBody(key, answer.orNull())),
        timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
    OpenCodeReadCache.shared.forgetModelCatalogs(server.persistenceID)
}

/** Connects with a login that is already on the server's machine (`POST /api/integration/{id}/connect/external`). */
internal suspend fun requestConnectIntegrationExternal(server: OpenCodeServer, integrationID: String, methodID: String, answer: OpenCodeFormAnswer) {
    perform(
        "/api/integration/${pathComponent(integrationID)}/connect/external",
        method = "POST",
        body = encodedBody(MethodBody(methodID, answer.orNull())),
        timeout = 90.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
    OpenCodeReadCache.shared.forgetModelCatalogs(server.persistenceID)
}

/** Has the server run a method's login command (`POST /api/integration/{id}/connect/command`): the attempt's ID. */
internal suspend fun requestStartIntegrationCommand(server: OpenCodeServer, integrationID: String, methodID: String): String {
    val payload = request<DataPayload<CommandAttemptPayload>>(
        "/api/integration/${pathComponent(integrationID)}/connect/command",
        method = "POST",
        body = encodedBody(MethodBody(methodID)),
        timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
    return payload.data.attemptID
}

internal suspend fun requestIntegrationCommandStatus(server: OpenCodeServer, integrationID: String, attemptID: String): OpenCodeCommandStatus {
    val payload = request<DataPayload<OAuthStatusPayload>>(
        "/api/integration/${pathComponent(integrationID)}/connect/command/${pathComponent(attemptID)}",
        timeout = 15.seconds,
        server = server,
    )
    val message = payload.data.message ?: ""
    val status = when (payload.data.status) {
        "complete" -> OpenCodeOAuthStatus.Complete
        "expired" -> OpenCodeOAuthStatus.Expired
        "failed" -> OpenCodeOAuthStatus.Failed(message)
        else -> OpenCodeOAuthStatus.Pending
    }
    if (status == OpenCodeOAuthStatus.Complete) OpenCodeReadCache.shared.forgetModelCatalogs(server.persistenceID)
    return OpenCodeCommandStatus(status, if (status == OpenCodeOAuthStatus.Pending) message else "")
}

internal suspend fun requestCancelIntegrationCommand(server: OpenCodeServer, integrationID: String, attemptID: String) {
    perform(
        "/api/integration/${pathComponent(integrationID)}/connect/command/${pathComponent(attemptID)}",
        method = "DELETE",
        timeout = 15.seconds,
        server = server,
    )
}

/** Makes a saved credential the one its provider uses (`POST /api/credential/{id}/activate`). */
internal suspend fun requestActivateCredential(server: OpenCodeServer, credentialID: String) {
    perform("/api/credential/${pathComponent(credentialID)}/activate", method = "POST", timeout = 20.seconds, server = server)
    OpenCodeReadCache.shared.forgetModelCatalogs(server.persistenceID)
}

/** Renames a saved credential (`PATCH /api/credential/{id}`). */
internal suspend fun requestRenameCredential(server: OpenCodeServer, credentialID: String, label: String) {
    perform(
        "/api/credential/${pathComponent(credentialID)}",
        method = "PATCH",
        body = encodedBody(LabelBody(label)),
        timeout = 20.seconds,
        server = server,
    )
}

/** Removes a saved credential (`DELETE /api/credential/{id}`). */
internal suspend fun requestRemoveCredential(server: OpenCodeServer, credentialID: String) {
    perform("/api/credential/${pathComponent(credentialID)}", method = "DELETE", timeout = 20.seconds, server = server)
    OpenCodeReadCache.shared.forgetModelCatalogs(server.persistenceID)
}
/** Starts the integration's first OAuth method (`GET /api/integration/{id}`, then `POST …/connect/oauth`). */
internal suspend fun requestStartIntegrationOAuth(server: OpenCodeServer, integrationID: String): OpenCodeOAuthAttempt {
    val id = pathComponent(integrationID)
    val info = request<DataPayload<IntegrationMethodsPayload>>("/api/integration/$id", timeout = 20.seconds, server = server)
    val methodID = info.data.methods.firstOrNull { it.type == "oauth" }?.id
        ?: throw OpenCodeClientError(localized(R.string.server_error_integration_no_sign_in))
    return requestStartIntegrationOAuthMethod(server, integrationID, methodID, emptyMap())
}

/** Starts one OAuth method (`POST /api/integration/{id}/connect/oauth`). */
internal suspend fun requestStartIntegrationOAuthMethod(
    server: OpenCodeServer,
    integrationID: String,
    methodID: String,
    answer: OpenCodeFormAnswer,
): OpenCodeOAuthAttempt {
    val payload = request<DataPayload<OAuthAttemptPayload>>(
        "/api/integration/${pathComponent(integrationID)}/connect/oauth",
        method = "POST",
        body = encodedBody(MethodBody(methodID, answer.orNull())),
        timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
    val url = runCatching { URI(payload.data.url) }.getOrNull()
    if (url == null || (url.scheme != "https" && url.scheme != "http")) throw OpenCodeClientError(localized(R.string.server_error_sign_in_url_invalid))
    return OpenCodeOAuthAttempt(
        attemptID = payload.data.attemptID,
        url = url,
        instructions = payload.data.instructions,
        mode = OpenCodeOAuthAttempt.Mode.entries.firstOrNull { it.rawValue == payload.data.mode } ?: OpenCodeOAuthAttempt.Mode.Auto,
        paste = payload.data.paste == true,
        notice = payload.data.notice ?: "",
    )
}
internal suspend fun requestIntegrationOAuthStatus(server: OpenCodeServer, integrationID: String, attemptID: String): OpenCodeOAuthStatus {
    val payload = request<DataPayload<OAuthStatusPayload>>(
        "/api/integration/${pathComponent(integrationID)}/connect/oauth/${pathComponent(attemptID)}",
        timeout = 15.seconds,
        server = server,
    )
    val status = when (payload.data.status) {
        "complete" -> OpenCodeOAuthStatus.Complete
        "expired" -> OpenCodeOAuthStatus.Expired
        "failed" -> OpenCodeOAuthStatus.Failed(payload.data.message ?: "")
        else -> OpenCodeOAuthStatus.Pending
    }
    if (status == OpenCodeOAuthStatus.Complete) OpenCodeReadCache.shared.forgetModelCatalogs(server.persistenceID)
    return status
}

internal suspend fun requestCompleteIntegrationOAuth(server: OpenCodeServer, integrationID: String, attemptID: String, code: String) {
    perform(
        "/api/integration/${pathComponent(integrationID)}/connect/oauth/${pathComponent(attemptID)}/complete",
        method = "POST",
        body = encodedBody(CodeBody(code)),
        timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
    OpenCodeReadCache.shared.forgetModelCatalogs(server.persistenceID)
}

internal suspend fun requestCancelIntegrationOAuth(server: OpenCodeServer, integrationID: String, attemptID: String) {
    perform(
        "/api/integration/${pathComponent(integrationID)}/connect/oauth/${pathComponent(attemptID)}",
        method = "DELETE",
        timeout = 15.seconds,
        server = server,
    )
}

internal fun MCPServerPayload.server(): OpenCodeMCPServer {
    val error = status.error ?: ""
    val mapped = when (status.status) {
        "connected" -> OpenCodeMCPServer.Status.Connected
        "pending" -> OpenCodeMCPServer.Status.Pending
        "disabled" -> OpenCodeMCPServer.Status.Disabled
        "failed" -> OpenCodeMCPServer.Status.Failed(error)
        "needs_auth" -> OpenCodeMCPServer.Status.NeedsAuth(error)
        else -> OpenCodeMCPServer.Status.Unknown(status.status)
    }
    return OpenCodeMCPServer(name, mapped, integrationID)
}

internal fun IntegrationPayload.accounts(): List<OpenCodeAccount> = connections.mapNotNull { connection ->
    when (connection.type) {
        "credential" -> {
            val method = connection.method?.let(OpenCodeAccount.Method::of) ?: return@mapNotNull null
            OpenCodeAccount(
                integrationID = id,
                provider = name,
                label = connection.label ?: "",
                method = method,
                credentialID = connection.id,
                problem = connection.status?.let { it.message ?: "" },
                identity = connection.experimental?.identity,
            )
        }
        "env" -> OpenCodeAccount(id, name, connection.name ?: "", OpenCodeAccount.Method.Environment)
        else -> null
    }
}
/** Finder-like name order (`localizedStandardCompare`). */
internal fun standardCollator(): Collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.SECONDARY }

/** No `location`: the server answers for its own working directory, so this never fans out. */
internal suspend fun requestServerCapabilities(server: OpenCodeServer): OpenCodeServerCapabilities {
    try {
        return coroutineScope {
            // Failures are values until awaited in order.
            val mcp = async { capturedRequest<LocatedPayload<List<MCPServerPayload>>>("/api/mcp", timeout = 20.seconds, server = server) }
            val skills = async { capturedRequest<LocatedPayload<List<OpenCodeAutocompleteSkill>>>("/api/skill", timeout = 20.seconds, server = server) }
            val integrations = async { capturedRequest<LocatedPayload<List<IntegrationPayload>>>("/api/integration", timeout = 20.seconds, server = server) }
            val config = async { capturedRequest<List<ConfigEntryPayload>>("/api/config", timeout = 20.seconds, server = server).getOrNull() }
            val mcpPayload = mcp.await().getOrThrow()
            val skillPayload = skills.await().getOrThrow()
            val integrationPayload = integrations.await().getOrThrow()
            val configEntries = config.await().orEmpty()
            val mcpConfigs = configEntries.flatMap { entry ->
                val servers = entry.info?.get("mcp") as? JsonObject ?: return@flatMap emptyList()
                servers.entries.mapNotNull { (name, value) ->
                    runCatching { WireJson.decodeFromJsonElement(OpenCodeMCPConfig.serializer(), value) }.getOrNull()?.let { name to it }
                }
            }.toMap()
            val customProviders = configEntries.flatMap { entry ->
                val providers = entry.info?.get("providers") as? JsonObject ?: return@flatMap emptyList()
                providers.entries.mapNotNull { (id, value) ->
                    val raw = value as? JsonObject ?: return@mapNotNull null
                    val settings = raw["settings"] as? JsonObject
                    OpenCodeCustomProvider(
                        id = id,
                        name = (raw["name"] as? JsonPrimitive)?.contentOrNull ?: id,
                        baseURL = (settings?.get("baseURL") as? JsonPrimitive)?.contentOrNull,
                        apiKey = (settings?.get("apiKey") as? JsonPrimitive)?.contentOrNull,
                        modelIDs = (raw["models"] as? JsonObject)?.keys?.toList().orEmpty(),
                        raw = raw,
                    )
                }
            }.associateBy { it.id }.values.sortedBy { it.name.lowercase() }
            val skillSources = configEntries.flatMap { entry ->
                (entry.info?.get("skills") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
            }.distinct()
            OpenCodeServerCapabilities(
                location = mcpPayload.location?.directory,
                mcpServers = mcpPayload.data.map { it.server().copy(config = mcpConfigs[it.name]) },
                skills = standardCollator().let { collator ->
                    skillPayload.data.sortedWith { a, b -> naturalCompare(a.name, b.name, collator) }
                },
                accounts = integrationPayload.data.flatMap { it.accounts() },
                integrations = integrationPayload.data.map { it.integration() },
                customProviders = customProviders,
                skillSources = skillSources,
            )
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: OpenCodeClientError) {
        throw error
    } catch (error: Exception) {
        throw OpenCodeClientError(error.message ?: localized(R.string.server_error_load_server_details))
    }
}

/** Adds or replaces one MCP server in the runtime set. */
internal suspend fun requestSetMCPConfig(server: OpenCodeServer, name: String, config: OpenCodeMCPConfig) {
    perform(
        "/api/experimental/mcp/${pathComponent(name)}",
        method = "PUT",
        body = encodedBody(MCPConfigBody(config)),
        timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
}

/** Persists one MCP definition in the highest-precedence config document, or removes it. */
internal suspend fun requestPersistMCPConfig(server: OpenCodeServer, name: String, config: OpenCodeMCPConfig?) {
    val value = config?.let { WireJson.encodeToJsonElement(OpenCodeMCPConfig.serializer(), it) }
    persistConfigEntry(server, "mcp", name, value)
}

/** Persists one custom provider definition, or removes it. */
internal suspend fun requestPersistCustomProvider(server: OpenCodeServer, id: String, config: JsonObject?) {
    persistConfigEntry(server, "providers", id, config)
}

private suspend fun persistConfigEntry(server: OpenCodeServer, section: String, name: String, value: JsonElement?) {
    updateConfigDocument(server) { info ->
        val current = info[section] as? JsonObject ?: JsonObject(emptyMap())
        val updated = JsonObject(if (value == null) current - name else current + (name to value))
        JsonObject(info + (section to updated))
    }
}

/** Writes a new skill into the global config's `skills/<name>/SKILL.md`, usable from every project. */
internal suspend fun requestCreateGlobalSkill(server: OpenCodeServer, name: String, description: String, body: String) {
    val safe = name.trim().replace(Regex("[^A-Za-z0-9_.-]"), "-")
    if (safe.isEmpty() || safe == "." || safe == "..") throw OpenCodeClientError(localized(R.string.server_error_skill_name_invalid))
    val document = request<List<ConfigEntryPayload>>("/api/config", timeout = 20.seconds, server = server)
        .lastOrNull { it.type == "document" && it.path != null && it.info != null }
        ?: throw OpenCodeClientError(localized(R.string.server_error_config_not_writable))
    val path = document.path ?: throw OpenCodeClientError(localized(R.string.server_error_config_not_writable))
    val skillPath = path.substringBeforeLast('/') + "/skills/" + safe + "/SKILL.md"
    val content = buildString {
        appendLine("---")
        appendLine("name: $safe")
        if (description.isNotBlank()) appendLine("description: ${description.trim().replace('\n', ' ')}")
        appendLine("---")
        append(body.trim())
        appendLine()
    }
    perform(
        "/api/experimental/fs/write",
        query = listOf("path" to skillPath),
        method = "POST",
        body = content.encodeToByteArray(),
        bodyMediaType = OCTET_STREAM_MEDIA_TYPE,
        timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
}

/** Persists the ordered paths and URLs OpenCode searches for skills. */
internal suspend fun requestSetSkillSources(server: OpenCodeServer, sources: List<String>) {
    updateConfigDocument(server) { info ->
        JsonObject(info + ("skills" to JsonArray(sources.map(::JsonPrimitive))))
    }
}

private suspend fun updateConfigDocument(server: OpenCodeServer, update: (JsonObject) -> JsonObject) {
    val document = request<List<ConfigEntryPayload>>("/api/config", timeout = 20.seconds, server = server)
        .lastOrNull { it.type == "document" && it.path != null && it.info != null }
        ?: throw OpenCodeClientError(localized(R.string.server_error_config_not_writable))
    val path = document.path ?: throw OpenCodeClientError(localized(R.string.server_error_config_not_writable))
    val info = document.info ?: JsonObject(emptyMap())
    perform(
        "/api/experimental/fs/write",
        query = listOf("path" to path),
        method = "POST",
        body = WireJson.encodeToString(JsonObject.serializer(), update(info)).encodeToByteArray(),
        bodyMediaType = OCTET_STREAM_MEDIA_TYPE,
        timeout = 30.seconds,
        idempotency = RequestIdempotency.Unsafe,
        server = server,
    )
}

/** Removes one MCP server from the runtime set. */
internal suspend fun requestRemoveMCP(server: OpenCodeServer, name: String) {
    perform(
        "/api/experimental/mcp/${pathComponent(name)}",
        method = "DELETE",
        timeout = 20.seconds,
        idempotency = RequestIdempotency.Idempotent,
        server = server,
    )
}

/** `POST /api/experimental/mcp/{server}/connect` or `/disconnect`. */
internal suspend fun requestSetMCPConnected(server: OpenCodeServer, name: String, connected: Boolean) {
    perform(
        "/api/experimental/mcp/${pathComponent(name)}/${if (connected) "connect" else "disconnect"}",
        method = "POST",
        timeout = 30.seconds,
        idempotency = mcpConnectionIdempotency(connected),
        server = server,
    )
}

@Serializable private data class MCPAppResourceBody(val sessionID: String, val uri: String)

@Serializable private data class MCPAppResource(val contents: List<JsonObject>)

/** `POST /api/experimental/mcp/{server}/app/resource`. A read of anything but the server's `ui://` resources waits for the person's permission. */
internal suspend fun requestMCPAppResource(server: OpenCodeServer, directory: String?, sessionID: String, mcpServer: String, uri: String): List<JsonObject> =
    request<DataPayload<MCPAppResource>>(
        "/api/experimental/mcp/${pathComponent(mcpServer)}/app/resource",
        query = locationQuery(directory),
        method = "POST",
        body = encodedBody(MCPAppResourceBody(sessionID, uri)),
        timeout = 5.minutes,
        server = server,
    ).data.contents

@Serializable private data class MCPAppCallBody(val sessionID: String, val name: String, val arguments: JsonObject)

/** `POST /api/experimental/mcp/{server}/app/call`. The answer waits for the tool, and for the person when the call asks permission. */
internal suspend fun requestCallMCPAppTool(
    server: OpenCodeServer,
    directory: String?,
    sessionID: String,
    mcpServer: String,
    name: String,
    arguments: JsonObject,
): JsonObject =
    request<DataPayload<JsonObject>>(
        "/api/experimental/mcp/${pathComponent(mcpServer)}/app/call",
        query = locationQuery(directory),
        method = "POST",
        body = encodedBody(MCPAppCallBody(sessionID, name, arguments)),
        timeout = 5.minutes,
        server = server,
    ).data

/**
 * Connect stops then starts the MCP server, so a repeat restarts it again: retried only when
 * provably unsent. Disconnect sets it Off the same either way.
 */
internal fun mcpConnectionIdempotency(connected: Boolean): RequestIdempotency =
    if (connected) RequestIdempotency.Unsafe else RequestIdempotency.Idempotent
