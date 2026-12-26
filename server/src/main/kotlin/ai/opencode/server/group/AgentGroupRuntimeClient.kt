package ai.opencode.server.group

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.server.OpenCodeClient
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.model.OpenCodeDelivery
import ai.opencode.server.model.OpenCodeModelRef
import ai.opencode.server.model.OpenCodeOutgoingAttachment
import ai.opencode.server.model.OpenCodePendingRequests
import ai.opencode.server.model.OpenCodePermissionReply
import ai.opencode.server.model.OpenCodeSession
import ai.opencode.server.sendPromptConfirming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
private data class GroupSessionLocation(val directory: String)

@Serializable
private data class GroupPermissionRule(val action: String, val resource: String, val effect: String)

@Serializable
private data class GroupSessionCreateBody(
    val location: GroupSessionLocation? = null,
    val title: String,
    val permissions: List<GroupPermissionRule>,
)

/** Server operations a group room uses, behind one dependency key so reducers never touch transport singletons. */
class AgentGroupRuntimeClient(
    val createSession: suspend (server: OpenCodeServer, directory: String, id: String?) -> OpenCodeSession,
    val archiveSession: suspend (server: OpenCodeServer, sessionID: String) -> Unit,
    val deleteSession: suspend (server: OpenCodeServer, sessionID: String) -> Unit,
    val renameSession: suspend (server: OpenCodeServer, sessionID: String, title: String) -> Unit,
    val switchModel: suspend (server: OpenCodeServer, sessionID: String, model: OpenCodeModelRef) -> Unit,
    /** Sends a prompt under one deduplicated message ID and returns that ID. */
    val sendPrompt: suspend (
        server: OpenCodeServer,
        sessionID: String,
        text: String,
        delivery: OpenCodeDelivery,
        attachments: List<OpenCodeOutgoingAttachment>,
    ) -> String,
    val interrupt: suspend (server: OpenCodeServer, sessionID: String) -> Boolean,
    val assistantReply: suspend (server: OpenCodeServer, sessionID: String, afterMessageID: String) -> String?,
    val isSessionActive: suspend (server: OpenCodeServer, sessionID: String) -> Boolean,
    val familyPendingRequests: suspend (server: OpenCodeServer, sessionIDs: List<String>, directory: String) -> OpenCodePendingRequests,
    val replyPermission: suspend (
        server: OpenCodeServer,
        sessionID: String,
        requestID: String,
        reply: OpenCodePermissionReply,
        message: String?,
    ) -> Unit,
    val events: (server: OpenCodeServer) -> Flow<ai.opencode.server.OpenCodeServerEvent>,
    /**
     * Creates an independent root session for a group member (never a `parentID` child, so
     * OpenCode does not inject `<background-result kind="subagent">` notifications into Supervisor),
     * with permission rules denying native `task`/`browser` delegation. Falls back on older servers.
     */
    val createGroupSession: suspend (
        server: OpenCodeServer,
        directory: String,
        title: String,
    ) -> OpenCodeSession = { server, directory, title ->
        val created = createSession(server, directory, null)
        try { renameSession(server, created.id, title) } catch (_: Exception) {}
        created.copy(serverTitle = title)
    },
) {
    companion object Key : DependencyKey<AgentGroupRuntimeClient> {
        override val liveValue: AgentGroupRuntimeClient = AgentGroupRuntimeClient(
            createSession = { server, directory, id -> dependency(OpenCodeClient).createSession(server, directory, id) },
            archiveSession = { server, sessionID -> dependency(OpenCodeClient).archiveSession(server, sessionID) },
            deleteSession = { server, sessionID -> dependency(OpenCodeClient).deleteSession(server, sessionID) },
            renameSession = { server, sessionID, title -> dependency(OpenCodeClient).renameSession(server, sessionID, title) },
            switchModel = { server, sessionID, model -> dependency(OpenCodeClient).switchModel(server, sessionID, model) },
            sendPrompt = { server, sessionID, text, delivery, attachments ->
                dependency(OpenCodeClient).sendPromptConfirming(server, sessionID, text, delivery, attachments = attachments)
            },
            interrupt = { server, sessionID -> dependency(OpenCodeClient).interrupt(server, sessionID) },
            assistantReply = { server, sessionID, afterMessageID ->
                dependency(OpenCodeClient).assistantReply(server, sessionID, afterMessageID)
            },
            isSessionActive = { server, sessionID -> dependency(OpenCodeClient).isSessionActive(server, sessionID) },
            familyPendingRequests = { server, sessionIDs, directory ->
                dependency(OpenCodeClient).familyPendingRequests(server, sessionIDs, directory)
            },
            replyPermission = { server, sessionID, requestID, reply, message ->
                dependency(OpenCodeClient).replyPermission(server, sessionID, requestID, reply, message)
            },
            events = { server -> dependency(OpenCodeClient).events(server) },
            createGroupSession = { server, directory, title ->
                try {
                    val payload = ai.opencode.server.live.request<ai.opencode.server.live.DataPayload<ai.opencode.server.live.SessionPayload>>(
                        "/api/session",
                        method = "POST",
                        body = ai.opencode.server.live.encodedBody(
                            GroupSessionCreateBody(
                                location = if (directory.isBlank()) null else GroupSessionLocation(directory),
                                title = title,
                                permissions = listOf(
                                    GroupPermissionRule(action = "subagent", resource = "*", effect = "deny"),
                                    GroupPermissionRule(action = "browser", resource = "*", effect = "deny"),
                                ),
                            ),
                        ),
                        idempotency = ai.opencode.server.retry.RequestIdempotency.Unsafe,
                        server = server,
                    )
                    ai.opencode.server.live.session(payload.data).copy(serverTitle = title)
                } catch (error: ai.opencode.server.OpenCodeClientError) {
                    val status = error.statusCode
                    if (status != null && status !in setOf(400, 404, 405, 422)) throw error
                    val created = dependency(OpenCodeClient).createSession(server, directory, null)
                    try { dependency(OpenCodeClient).renameSession(server, created.id, title) } catch (_: Exception) {}
                    created.copy(serverTitle = title)
                }
            },
        )

        override val testValue: AgentGroupRuntimeClient
            get() = unimplemented()

        private fun unimplemented(): AgentGroupRuntimeClient = AgentGroupRuntimeClient(
            createSession = { _, _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.createSession") },
            archiveSession = { _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.archiveSession") },
            deleteSession = { _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.deleteSession") },
            renameSession = { _, _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.renameSession") },
            switchModel = { _, _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.switchModel") },
            sendPrompt = { _, _, _, _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.sendPrompt") },
            interrupt = { _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.interrupt") },
            assistantReply = { _, _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.assistantReply") },
            isSessionActive = { _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.isSessionActive") },
            familyPendingRequests = { _, _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.familyPendingRequests") },
            replyPermission = { _, _, _, _, _ -> throw AssertionError("Unimplemented: AgentGroupRuntimeClient.replyPermission") },
            events = { emptyFlow() },
        )
    }
}

/** Persists group rosters, timelines and undelivered inboxes as one JSON file per group. */
class AgentGroupStoreClient(
    val save: suspend (AgentGroupSnapshot) -> Unit,
    val load: suspend (groupID: String) -> AgentGroupSnapshot?,
    val list: suspend () -> List<AgentGroupSnapshot>,
    val remove: suspend (groupID: String) -> Unit,
) {
    companion object Key : DependencyKey<AgentGroupStoreClient> {
        override val liveValue: AgentGroupStoreClient by lazy {
            AgentGroupStoreClient(
                save = { snapshot ->
                    withContext(Dispatchers.IO) {
                        val directory = rootDirectory()
                        if (!directory.isDirectory) directory.mkdirs()
                        val target = fileFor(directory, snapshot.group.id)
                        val temporary = File(directory, ".${target.name}.tmp")
                        temporary.writeText(AgentGroupCodec.encode(snapshot), Charsets.UTF_8)
                        try {
                            java.nio.file.Files.move(
                                temporary.toPath(),
                                target.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                            )
                        } catch (_: Exception) {
                            java.nio.file.Files.move(
                                temporary.toPath(),
                                target.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            )
                        }
                    }
                },
                load = { groupID ->
                    withContext(Dispatchers.IO) {
                        val file = fileFor(rootDirectory(), groupID)
                        if (!file.isFile) return@withContext null
                        try {
                            AgentGroupCodec.decode(file.readText(Charsets.UTF_8))
                        } catch (_: Exception) {
                            null
                        }
                    }
                },
                list = {
                    withContext(Dispatchers.IO) {
                        val directory = rootDirectory()
                        val files = directory.listFiles { file -> file.isFile && file.extension == "json" }.orEmpty()
                        files.mapNotNull { file ->
                            try {
                                AgentGroupCodec.decode(file.readText(Charsets.UTF_8))
                            } catch (_: Exception) {
                                null
                            }
                        }.sortedByDescending { it.group.updatedAt }
                    }
                },
                remove = { groupID ->
                    withContext(Dispatchers.IO) {
                        fileFor(rootDirectory(), groupID).delete()
                        Unit
                    }
                },
            )
        }

        override val testValue: AgentGroupStoreClient = AgentGroupStoreClient(
            save = {},
            load = { null },
            list = { emptyList() },
            remove = {},
        )

        private fun rootDirectory(): File = File(dependency(AppContext).applicationContext.filesDir, DIRECTORY_NAME)

        private fun fileFor(directory: File, groupID: String): File {
            require(groupID.isNotEmpty() && groupID.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                "Invalid group ID"
            }
            return File(directory, "$groupID.json")
        }

        private const val DIRECTORY_NAME = "agent-groups"
    }
}
