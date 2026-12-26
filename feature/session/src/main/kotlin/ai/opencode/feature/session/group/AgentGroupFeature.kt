package ai.opencode.feature.session.group

import ai.opencode.core.dependencies.Clock
import ai.opencode.core.dependencies.DateClient
import ai.opencode.core.dependencies.UuidClient
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.Reducer
import ai.opencode.core.store.cancellable
import ai.opencode.server.OpenCodeClientError
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.OpenCodeServerEvent
import ai.opencode.server.group.AgentGroup
import ai.opencode.server.group.AgentGroupAutonomy
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupMemberKind
import ai.opencode.server.group.AgentGroupMemberStatus
import ai.opencode.server.group.AgentGroupRuntimeClient
import ai.opencode.server.group.AgentGroupSnapshot
import ai.opencode.server.group.AgentGroupStoreClient
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.group.AgentRequestStatus
import ai.opencode.server.group.GroupEnvelope
import ai.opencode.server.group.GroupTool
import ai.opencode.server.group.GroupToolCall
import ai.opencode.server.group.GroupToolsClient
import ai.opencode.server.group.GroupToolsEvent
import ai.opencode.server.group.GroupToolsProtocol
import ai.opencode.server.group.GroupToolsTarget
import ai.opencode.server.group.SystemNoticeKind
import ai.opencode.server.model.OpenCodeDelivery
import ai.opencode.server.model.OpenCodeFormRequest
import ai.opencode.server.model.OpenCodeModelRef
import ai.opencode.server.model.OpenCodePermissionReply
import ai.opencode.server.model.OpenCodePermissionRequest
import ai.opencode.server.model.OpenCodeSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * One AI Agent Group room: a Supervisor session plus member sessions on one OpenCode server,
 * bridged by group MCP tools and a per-member inbox scheduler. Pure transitions here; side effects
 * go through [AgentGroupRuntimeClient], [GroupToolsClient] and [AgentGroupStoreClient].
 */
class AgentGroupFeature : Reducer<AgentGroupFeature.State, AgentGroupFeature.Action> {

    enum class SocketStatus { Idle, Connecting, Attached, Waiting, Unavailable }

    data class ActiveMemberTurn(
        val anchorMessageID: String,
        val spokeViaTool: Boolean = false,
    )

    data class MemberSpawnDraft(
        val spawnKey: String,
        val name: String,
        val role: String,
        val instructions: String,
        val kind: AgentGroupMemberKind = AgentGroupMemberKind.Member,
        val model: OpenCodeModelRef? = null,
        val firstTask: String? = null,
        val firstTaskSender: String = "Supervisor",
        val isUserRequest: Boolean = false,
        val colorIndex: Int = 0,
        val sourceRequestID: String? = null,
    )

    data class State(
        val server: OpenCodeServer,
        val group: AgentGroup,
        val members: List<AgentGroupMember> = emptyList(),
        val timeline: List<AgentGroupTimelineItem> = emptyList(),
        val inboxes: Map<String, List<GroupEnvelope>> = emptyMap(),
        val pendingPermissions: List<OpenCodePermissionRequest> = emptyList(),
        val pendingForms: List<OpenCodeFormRequest> = emptyList(),
        val socketStatus: SocketStatus = SocketStatus.Idle,
        val connection: UUID? = null,
        val socketFailures: Int = 0,
        val inFlightDeliveries: Set<String> = emptySet(),
        val reservedNames: Set<String> = emptySet(),
        val activeTurns: Map<String, ActiveMemberTurn> = emptyMap(),
        val deliveryAttempts: Map<String, Int> = emptyMap(),
        val turnsUsed: Int = 0,
        val budgetPaused: Boolean = false,
        val hasStarted: Boolean = false,
    ) {
        val supervisor: AgentGroupMember? get() = members.firstOrNull { it.isSupervisor && it.isActive }
        val activeMembers: List<AgentGroupMember> get() = members.filter { it.isActive }
        val groupSessionIDs: Set<String> get() = activeMembers.map { it.sessionID }.toSet()

        fun memberBySessionID(sessionID: String?): AgentGroupMember? =
            sessionID?.let { id -> members.firstOrNull { it.sessionID == id && it.isActive } }

        fun memberByName(name: String): AgentGroupMember? {
            val cleaned = name.trim().removePrefix("@").trim()
            if (cleaned.isEmpty()) return null
            return activeMembers.firstOrNull { it.name.equals(cleaned, ignoreCase = true) }
        }

        fun snapshot(): AgentGroupSnapshot = AgentGroupSnapshot(
            group = group,
            members = members,
            timeline = timeline,
            inboxes = inboxes,
            turnsUsed = turnsUsed,
        )

        companion object {
            fun fresh(server: OpenCodeServer, group: AgentGroup): State = State(server = server, group = group)

            fun restored(server: OpenCodeServer, snapshot: AgentGroupSnapshot): State = State(
                server = server,
                group = snapshot.group,
                members = snapshot.members.map { member ->
                    if (member.status == AgentGroupMemberStatus.Removed) member
                    else member.copy(status = AgentGroupMemberStatus.Idle)
                },
                timeline = snapshot.timeline,
                inboxes = snapshot.inboxes,
                turnsUsed = snapshot.turnsUsed,
            )
        }
    }

    sealed interface Action {
        data object Started : Action
        data object Stopped : Action

        data class SocketEvent(val event: GroupToolsEvent) : Action
        data object RetrySocket : Action
        data class ServerStreamEvent(val event: OpenCodeServerEvent) : Action
        data class ActivityReconciled(val activeByMemberID: Map<String, Boolean>) : Action
        data class RequestsLoaded(
            val permissions: List<OpenCodePermissionRequest>,
            val forms: List<OpenCodeFormRequest>,
        ) : Action

        data class UserSentMessage(val text: String, val mentions: List<String> = emptyList()) : Action
        data object PauseToggled : Action
        data object ContinueAfterBudgetTapped : Action
        data object InterruptAllTapped : Action
        data class AutonomyChanged(val autonomy: AgentGroupAutonomy) : Action
        data class ApproveAgentRequest(val requestID: String) : Action
        data class DeclineAgentRequest(val requestID: String) : Action
        data class RemoveMember(val memberID: String) : Action
        data class MemberAddedManually(
            val name: String,
            val role: String,
            val instructions: String,
            val model: OpenCodeModelRef? = null,
            val firstTask: String? = null,
        ) : Action
        data class PermissionReplied(
            val sessionID: String,
            val requestID: String,
            val reply: OpenCodePermissionReply,
            val message: String? = null,
        ) : Action
        data class MemberModelChanged(val memberID: String, val model: OpenCodeModelRef) : Action

        data class MemberSessionCreated(val draft: MemberSpawnDraft, val result: Result<OpenCodeSession>) : Action
        data class PromptDeliveryFinished(
            val memberID: String,
            val envelopes: List<GroupEnvelope>,
            val result: Result<String>,
        ) : Action
        data class DeliveryRetryElapsed(val memberID: String) : Action
        data class TurnFallbackResolved(val memberID: String, val replyText: String?) : Action
        data object RequestsRefreshRequested : Action
    }

    sealed interface CancelID {
        data object Socket : CancelID
        data object SocketRetry : CancelID
        data object ServerEvents : CancelID
        data object Persist : CancelID
        data object RequestsRefresh : CancelID
        data object ActivityReconcile : CancelID
        data class Delivery(val memberID: String) : CancelID
        data class DeliveryRetry(val memberID: String) : CancelID
    }

    override fun reduce(state: State, action: Action): Reduced<State, Action> {
        val result = reduceAction(state, action)
        return if (result.state == state) result
        else result.copy(effect = Effect.merge(result.effect, persistEffect(result.state)))
    }

    private fun reduceAction(state: State, action: Action): Reduced<State, Action> = when (action) {
        Action.Started -> {
            if (state.hasStarted) Reduced(state)
            else startEverything(state.copy(hasStarted = true))
        }

        Action.Stopped -> Reduced(
            state.copy(hasStarted = false, socketStatus = SocketStatus.Idle, connection = null),
            Effect.cancel(listOf(CancelID.Socket, CancelID.SocketRetry, CancelID.ServerEvents)),
        )

        is Action.SocketEvent -> reduceSocketEvent(state, action.event)
        Action.RetrySocket ->
            if (state.socketStatus != SocketStatus.Waiting) Reduced(state)
            else Reduced(state.copy(socketStatus = SocketStatus.Connecting), socketConnectEffect(state))

        is Action.ServerStreamEvent -> reduceServerStreamEvent(state, action.event)

        is Action.ActivityReconciled -> {
            var members = state.members
            var changed = false
            members = members.map { member ->
                if (!member.isActive) return@map member
                val active = action.activeByMemberID[member.sessionID]
                val nextStatus = when {
                    active == true && member.status == AgentGroupMemberStatus.Idle -> AgentGroupMemberStatus.Working
                    active == false && member.status == AgentGroupMemberStatus.Working && member.id !in state.inFlightDeliveries -> AgentGroupMemberStatus.Idle
                    else -> member.status
                }
                if (nextStatus != member.status) {
                    changed = true
                    member.copy(status = nextStatus)
                } else member
            }
            if (!changed) Reduced(state)
            else scheduleDeliveries(state.copy(members = members))
        }

        is Action.RequestsLoaded -> reduceRequestsLoaded(state, action.permissions, action.forms)

        is Action.UserSentMessage -> reduceUserMessage(state, action.text, action.mentions)

        Action.PauseToggled -> {
            val paused = !state.group.isPaused
            val now = now()
            val updated = state.copy(
                group = state.group.copy(isPaused = paused, updatedAt = now),
            ).withNotice(if (paused) SystemNoticeKind.Paused else SystemNoticeKind.Resumed)
            if (paused) Reduced(updated) else scheduleDeliveries(updated)
        }

        Action.ContinueAfterBudgetTapped -> {
            val updated = state.copy(budgetPaused = false, turnsUsed = 0, group = state.group.copy(isPaused = false, isFinished = false))
            scheduleDeliveries(updated)
        }

        Action.InterruptAllTapped -> interruptAll(state)

        is Action.AutonomyChanged ->
            if (state.group.autonomy == action.autonomy) Reduced(state)
            else Reduced(state.copy(group = state.group.copy(autonomy = action.autonomy, updatedAt = now())))

        is Action.ApproveAgentRequest -> approveAgentRequest(state, action.requestID)
        is Action.DeclineAgentRequest -> declineAgentRequest(state, action.requestID)
        is Action.RemoveMember -> removeMember(state, action.memberID)

        is Action.MemberAddedManually -> addMemberManually(state, action)

        is Action.PermissionReplied -> {
            val runtime = dependency(AgentGroupRuntimeClient)
            val server = state.server
            val nextPermissions = state.pendingPermissions.filterNot { it.id == action.requestID }
            val effect = Effect.run<Action>(
                onError = { error, send ->
                    AppLog.network.notice { "group permission reply failed: ${logName(error)}" }
                    send(Action.RequestsRefreshRequested)
                },
            ) { send ->
                runtime.replyPermission(server, action.sessionID, action.requestID, action.reply, action.message)
                send(Action.RequestsRefreshRequested)
            }
            Reduced(state.copy(pendingPermissions = nextPermissions), effect)
        }

        is Action.MemberModelChanged -> {
            val member = state.members.firstOrNull { it.id == action.memberID && it.isActive } ?: return Reduced(state)
            val runtime = dependency(AgentGroupRuntimeClient)
            val server = state.server
            val nextMembers = state.members.map {
                if (it.id == member.id) it.copy(model = action.model) else it
            }
            Reduced(
                state.copy(members = nextMembers),
                Effect.run(onError = { error, _ -> AppLog.network.notice { "group model switch failed: ${logName(error)}" } }) {
                    runtime.switchModel(server, member.sessionID, action.model)
                },
            )
        }

        is Action.MemberSessionCreated -> reduceMemberSessionCreated(state, action.draft, action.result)
        is Action.PromptDeliveryFinished -> reducePromptDeliveryFinished(state, action.memberID, action.envelopes, action.result)

        is Action.DeliveryRetryElapsed -> scheduleDeliveries(state)

        is Action.TurnFallbackResolved -> {
            val member = state.members.firstOrNull { it.id == action.memberID && it.isActive } ?: return Reduced(state)
            var next = state.copy(members = state.members.map {
                if (it.id == member.id) it.copy(status = AgentGroupMemberStatus.Idle) else it
            })
            val text = action.replyText?.trim()
            if (!text.isNullOrEmpty() && !GroupPrompts.isSilentReply(text)) {
                next = next.withTimeline(
                    AgentGroupTimelineItem.AgentText(
                        id = newID(),
                        memberID = member.id,
                        text = text,
                        createdAt = now(),
                        isFallback = true,
                    ),
                )
                val mentioned = GroupPrompts.extractMentionNames(text)
                    .mapNotNull { next.memberByName(it) }
                    .filter { it.id != member.id }
                if (mentioned.isNotEmpty()) {
                    val envelope = GroupEnvelope(
                        id = newID(),
                        senderLabel = GroupPrompts.senderLabelFor(member),
                        text = text,
                        createdAt = now(),
                    )
                    for (target in mentioned) next = next.withEnqueued(target.id, envelope)
                }
            }
            scheduleDeliveries(next)
        }

        Action.RequestsRefreshRequested -> Reduced(state, refreshRequestsEffect(state))
    }

    // MARK: Lifecycle, socket and stream

    private fun startEverything(state: State): Reduced<State, Action> {
        val streamEffect = Effect.run<Action> { send ->
            val clock = dependency(Clock)
            val runtime = dependency(AgentGroupRuntimeClient)
            var failures = 0
            while (currentCoroutineContext().isActive) {
                try {
                    runtime.events(state.server).collect { event -> send(Action.ServerStreamEvent(event)) }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    AppLog.stream.notice { "group event stream ended: ${logName(error)}" }
                }
                failures = minOf(failures + 1, 5)
                clock.sleep(minOf(30, 1 shl failures).seconds)
            }
        }.cancellable(CancelID.ServerEvents, cancelInFlight = true)

        var next = state.copy(socketStatus = SocketStatus.Connecting)
        val effects = mutableListOf<Effect<Action>>(
            socketConnectEffect(state),
            streamEffect,
            refreshRequestsEffect(state),
            reconcileActivityEffect(state),
        )

        if (state.supervisor == null) {
            val name = "Supervisor"
            next = next.copy(reservedNames = next.reservedNames + name.lowercase())
            val draft = MemberSpawnDraft(
                spawnKey = newID(),
                name = name,
                role = "Group Supervisor",
                instructions = GroupPrompts.supervisorInstructions(state.group),
                kind = AgentGroupMemberKind.Supervisor,
                model = state.group.supervisorModel,
                firstTask = state.group.originalRequest.ifBlank { "Introduce yourself in the group and ask the user what they would like to build." },
                firstTaskSender = "User",
                isUserRequest = true,
                colorIndex = 0,
            )
            effects += memberSpawnEffect(state, draft, toolCall = null)
        }
        return Reduced(next, Effect.merge(effects))
    }

    private fun socketConnectEffect(state: State): Effect<Action> {
        val groupTools = dependency(GroupToolsClient)
        val target = GroupToolsTarget(state.server, state.group.directory, GroupTool.entries.toSet())
        return Effect.run<Action> { send ->
            groupTools.connect(target).collect { event -> send(Action.SocketEvent(event)) }
        }.cancellable(CancelID.Socket, cancelInFlight = true)
    }

    private fun reduceSocketEvent(state: State, event: GroupToolsEvent): Reduced<State, Action> = when (event) {
        is GroupToolsEvent.Attached -> {
            if (state.socketStatus == SocketStatus.Unavailable) Reduced(state)
            else Reduced(state.copy(socketStatus = SocketStatus.Attached, connection = event.connection, socketFailures = 0))
        }

        is GroupToolsEvent.Call -> reduceGroupToolCall(state, event.call)

        is GroupToolsEvent.Closed -> {
            if (state.socketStatus == SocketStatus.Unavailable) Reduced(state)
            else {
                val clock = dependency(Clock)
                val delay = socketBackoff(state.socketFailures)
                val retry = Effect.run<Action> { send ->
                    clock.sleep(delay)
                    send(Action.RetrySocket)
                }.cancellable(CancelID.SocketRetry, cancelInFlight = true)
                Reduced(
                    state.copy(
                        socketStatus = SocketStatus.Waiting,
                        connection = if (state.connection == event.connection) null else state.connection,
                        socketFailures = state.socketFailures + 1,
                    ),
                    Effect.merge(Effect.cancel(CancelID.Socket), retry),
                )
            }
        }

        is GroupToolsEvent.Unavailable -> {
            val alreadyNoted = state.timeline.any {
                it is AgentGroupTimelineItem.SystemNotice && it.kind == SystemNoticeKind.ToolsUnavailable
            }
            var next = state.copy(socketStatus = SocketStatus.Unavailable, connection = null)
            if (!alreadyNoted) {
                next = next.withNotice(SystemNoticeKind.ToolsUnavailable)
            }
            Reduced(
                next,
                Effect.cancel(listOf(CancelID.Socket, CancelID.SocketRetry)),
            )
        }
    }

    private fun reduceServerStreamEvent(state: State, event: OpenCodeServerEvent): Reduced<State, Action> = when (event) {
        is OpenCodeServerEvent.ExecutionStarted -> {
            val member = state.memberBySessionID(event.sessionID) ?: return Reduced(state)
            val members = state.members.map {
                if (it.id == member.id) it.copy(status = AgentGroupMemberStatus.Working) else it
            }
            Reduced(state.copy(members = members, deliveryAttempts = state.deliveryAttempts - member.id))
        }

        is OpenCodeServerEvent.ExecutionEnded -> {
            val member = state.memberBySessionID(event.sessionID) ?: return Reduced(state)
            val turn = state.activeTurns[member.id]
            val withoutTurn = state.copy(activeTurns = state.activeTurns - member.id)
            if (turn != null && !turn.spokeViaTool) {
                val runtime = dependency(AgentGroupRuntimeClient)
                val server = state.server
                val fetch = Effect.run<Action>(
                    onError = { _, send -> send(Action.TurnFallbackResolved(member.id, null)) },
                ) { send ->
                    val reply = try {
                        runtime.assistantReply(server, member.sessionID, turn.anchorMessageID)
                    } catch (_: Exception) {
                        null
                    }
                    send(Action.TurnFallbackResolved(member.id, reply))
                }
                Reduced(withoutTurn, Effect.merge(fetch, refreshRequestsEffect(withoutTurn)))
            } else {
                val idleMembers = withoutTurn.members.map {
                    if (it.id == member.id) it.copy(status = AgentGroupMemberStatus.Idle) else it
                }
                val scheduled = scheduleDeliveries(withoutTurn.copy(members = idleMembers))
                Reduced(scheduled.state, Effect.merge(scheduled.effect, refreshRequestsEffect(scheduled.state)))
            }
        }

        is OpenCodeServerEvent.SessionDeleted -> {
            val member = state.memberBySessionID(event.sessionID) ?: return Reduced(state)
            val removedMembers = state.members.map {
                if (it.id == member.id) it.copy(status = AgentGroupMemberStatus.Removed) else it
            }
            val next = state.copy(
                members = removedMembers,
                inboxes = state.inboxes - member.id,
                activeTurns = state.activeTurns - member.id,
                inFlightDeliveries = state.inFlightDeliveries - member.id,
            ).withNotice(SystemNoticeKind.MemberLeft, member.name)
            Reduced(next, Effect.send(Action.RequestsRefreshRequested))
        }

        is OpenCodeServerEvent.AttentionChanged -> Reduced(state, refreshRequestsEffect(state))
        is OpenCodeServerEvent.Connected -> Reduced(
            state,
            Effect.merge(refreshRequestsEffect(state), reconcileActivityEffect(state)),
        )

        else -> Reduced(state)
    }

    private fun reduceRequestsLoaded(
        state: State,
        permissions: List<OpenCodePermissionRequest>,
        forms: List<OpenCodeFormRequest>,
    ): Reduced<State, Action> {
        val ids = state.groupSessionIDs
        val filteredPermissions = permissions.filter { it.sessionID in ids }
        val filteredForms = forms.filter { it.sessionID in ids }
        val permissionSessions = filteredPermissions.map { it.sessionID }.toSet()
        val formSessions = filteredForms.map { it.sessionID }.toSet()
        val members = state.members.map { member ->
            if (!member.isActive) return@map member
            val needsApproval = member.sessionID in permissionSessions || member.sessionID in formSessions
            val status = when {
                needsApproval -> AgentGroupMemberStatus.WaitingApproval
                member.status == AgentGroupMemberStatus.WaitingApproval ->
                    if (member.id in state.activeTurns) AgentGroupMemberStatus.Working else AgentGroupMemberStatus.Idle
                else -> member.status
            }
            if (status != member.status) member.copy(status = status) else member
        }
        return Reduced(
            state.copy(members = members, pendingPermissions = filteredPermissions, pendingForms = filteredForms),
        )
    }

    // MARK: User actions

    private fun reduceUserMessage(state: State, text: String, mentions: List<String>): Reduced<State, Action> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Reduced(state)
        val now = now()
        var next = state.copy(
            group = state.group.copy(isFinished = false, updatedAt = now),
            turnsUsed = 0,
            budgetPaused = false,
            deliveryAttempts = emptyMap(),
        )
        val mentionedNames = (mentions + GroupPrompts.extractMentionNames(trimmed)).distinctBy { it.lowercase() }
        val mentionedMembers = mentionedNames.mapNotNull { next.memberByName(it) }.distinctBy { it.id }

        next = next.withTimeline(
            AgentGroupTimelineItem.UserText(
                id = newID(),
                text = trimmed,
                mentions = mentionedMembers.map { it.name },
                createdAt = now,
            ),
        )

        val envelope = GroupEnvelope(
            id = newID(),
            senderLabel = "User",
            text = trimmed,
            isUser = true,
            priority = true,
            createdAt = now,
        )
        if (mentionedMembers.isNotEmpty()) {
            for (member in mentionedMembers) next = next.withEnqueued(member.id, envelope)
        } else {
            val supervisor = next.supervisor
            next = next.withEnqueued(supervisor?.id ?: SUPERVISOR_PENDING_KEY, envelope)
        }
        return scheduleDeliveries(next)
    }

    private fun interruptAll(state: State): Reduced<State, Action> {
        val runtime = dependency(AgentGroupRuntimeClient)
        val server = state.server
        val workingSessions = state.activeMembers
            .filter { it.status == AgentGroupMemberStatus.Working || it.id in state.activeTurns }
            .map { it.sessionID }
        val effect = Effect.run<Action>(
            onError = { error, _ -> AppLog.network.notice { "group interrupt failed: ${logName(error)}" } },
        ) {
            for (sessionID in workingSessions) {
                try { runtime.interrupt(server, sessionID) } catch (_: Exception) {}
            }
        }
        val members = state.members.map {
            if (it.isActive) it.copy(status = AgentGroupMemberStatus.Idle) else it
        }
        val next = state.copy(
            members = members,
            inboxes = emptyMap(),
            activeTurns = emptyMap(),
            inFlightDeliveries = emptySet(),
            deliveryAttempts = emptyMap(),
        ).withNotice(SystemNoticeKind.Interrupted)
        return Reduced(next, effect)
    }

    private fun approveAgentRequest(state: State, requestID: String): Reduced<State, Action> {
        val item = state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>()
            .firstOrNull {
                it.requestID == requestID &&
                    (it.status == AgentRequestStatus.PendingUser || it.status == AgentRequestStatus.PendingSupervisor)
            }
            ?: return Reduced(state)
        val activeCount = state.activeMembers.size + state.reservedNames.size
        if (activeCount >= state.group.maxMembers) {
            return Reduced(state.withNotice(SystemNoticeKind.GroupFull, state.group.maxMembers.toString()))
        }
        val name = uniqueHumanName(state, item.suggestedName, item.role)
        val requester = state.members.firstOrNull { it.id == item.requesterMemberID }
        val draft = MemberSpawnDraft(
            spawnKey = newID(),
            name = name,
            role = item.role,
            instructions = buildString {
                appendLine("Specialist role in this group: ${item.role}.")
                appendLine("You were brought in to handle: ${item.reason}")
                append("Coordinate with ${requester?.name ?: "the team"} and the Supervisor; stay focused on your specialty.")
            },
            model = state.group.defaultModel,
            firstTask = item.reason,
            firstTaskSender = requester?.let { GroupPrompts.senderLabelFor(it) } ?: "Supervisor",
            colorIndex = nextColorIndex(state),
            sourceRequestID = requestID,
        )
        val next = state.copy(reservedNames = state.reservedNames + name.lowercase())
        return Reduced(next, memberSpawnEffect(state, draft, toolCall = null))
    }

    private fun declineAgentRequest(state: State, requestID: String): Reduced<State, Action> {
        val item = state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>()
            .firstOrNull {
                it.requestID == requestID &&
                    (it.status == AgentRequestStatus.PendingUser || it.status == AgentRequestStatus.PendingSupervisor)
            }
            ?: return Reduced(state)
        val now = now()
        var next = state.copy(
            timeline = state.timeline.map { entry ->
                if (entry is AgentGroupTimelineItem.AgentRequestItem && entry.requestID == requestID) {
                    entry.copy(status = AgentRequestStatus.Declined, updatedAt = now)
                } else entry
            },
        )
        next = next.withNotice(SystemNoticeKind.RequestDeclined, item.role)
        val supervisorID = next.supervisor?.id
        if (supervisorID != null) {
            next = next.withEnqueued(
                supervisorID,
                GroupEnvelope(
                    id = newID(),
                    senderLabel = "User",
                    text = "I declined adding a new \"${item.role}\" agent. Continue with the existing team.",
                    isUser = true,
                    priority = true,
                    createdAt = now,
                ),
            )
        }
        return scheduleDeliveries(next)
    }

    private fun removeMember(state: State, memberID: String): Reduced<State, Action> {
        val member = state.members.firstOrNull { it.id == memberID && it.isActive && !it.isSupervisor } ?: return Reduced(state)
        val runtime = dependency(AgentGroupRuntimeClient)
        val server = state.server
        val effect = Effect.run<Action>(
            onError = { error, _ -> AppLog.network.notice { "group archive member failed: ${logName(error)}" } },
        ) {
            runtime.archiveSession(server, member.sessionID)
        }
        val members = state.members.map {
            if (it.id == memberID) it.copy(status = AgentGroupMemberStatus.Removed) else it
        }
        var next = state.copy(
            members = members,
            inboxes = state.inboxes - memberID,
            activeTurns = state.activeTurns - memberID,
            inFlightDeliveries = state.inFlightDeliveries - memberID,
        ).withNotice(SystemNoticeKind.MemberRemoved, member.name, member.role)
        next.supervisor?.let { supervisor ->
            next = next.withEnqueued(
                supervisor.id,
                GroupEnvelope(
                    id = newID(),
                    senderLabel = "User",
                    text = "I removed ${member.name} (${member.role}) from the group. Reassign their unfinished work if needed.",
                    isUser = true,
                    priority = true,
                    createdAt = now(),
                ),
            )
        }
        val scheduled = scheduleDeliveries(next)
        return Reduced(scheduled.state, Effect.merge(effect, scheduled.effect))
    }

    private fun addMemberManually(state: State, action: Action.MemberAddedManually): Reduced<State, Action> {
        val name = action.name.trim().take(40)
        val role = action.role.trim().take(80)
        if (name.isEmpty() || role.isEmpty() || '\n' in name) return Reduced(state)
        if (state.memberByName(name) != null || name.lowercase() in state.reservedNames) {
            return Reduced(state.withNotice(SystemNoticeKind.DuplicateName, name))
        }
        if (state.activeMembers.size + state.reservedNames.size >= state.group.maxMembers) {
            return Reduced(state.withNotice(SystemNoticeKind.GroupFull, state.group.maxMembers.toString()))
        }
        val draft = MemberSpawnDraft(
            spawnKey = newID(),
            name = name,
            role = role,
            instructions = action.instructions.trim().ifEmpty { "Own the ${role} responsibilities for this group's goal and coordinate with teammates." },
            model = action.model ?: state.group.defaultModel,
            firstTask = action.firstTask?.trim()?.ifEmpty { null }
                ?: "You just joined the group. Review your role and the group goal, then share one short update in the group.",
            firstTaskSender = "User",
            isUserRequest = true,
            colorIndex = nextColorIndex(state),
        )
        val next = state.copy(reservedNames = state.reservedNames + name.lowercase())
        return Reduced(next, memberSpawnEffect(state, draft, toolCall = null))
    }

    // MARK: Effect results and scheduler

    private fun reduceMemberSessionCreated(
        state: State,
        draft: MemberSpawnDraft,
        result: Result<OpenCodeSession>,
    ): Reduced<State, Action> {
        val session = result.getOrNull()
        val withoutReservation = state.copy(reservedNames = state.reservedNames - draft.name.lowercase())
        if (session == null) {
            var next = withoutReservation.withNotice(SystemNoticeKind.MemberAddFailed, draft.name, draft.role)
            draft.sourceRequestID?.let { reqID ->
                next = next.markRequest(reqID, AgentRequestStatus.PendingUser, null)
            }
            return Reduced(next)
        }
        if (withoutReservation.members.any { it.sessionID == session.id }) return Reduced(withoutReservation)

        val now = now()
        val member = AgentGroupMember(
            id = newID(),
            name = draft.name,
            role = draft.role,
            kind = draft.kind,
            instructions = draft.instructions,
            sessionID = session.id,
            model = draft.model,
            colorIndex = draft.colorIndex,
            status = AgentGroupMemberStatus.Idle,
            currentTask = draft.firstTask?.lineSequence()?.firstOrNull()?.take(120),
            hasReceivedBootstrap = false,
            joinedAt = now,
        )
        var next = withoutReservation.copy(
            members = withoutReservation.members + member,
        ).withTimeline(
            AgentGroupTimelineItem.MemberJoined(
                id = newID(),
                memberID = member.id,
                name = member.name,
                role = member.role,
                bySupervisor = draft.kind == AgentGroupMemberKind.Member && !draft.isUserRequest,
                createdAt = now,
            ),
        )

        if (member.isSupervisor) {
            val pending = next.inboxes[SUPERVISOR_PENDING_KEY].orEmpty()
            next = next.copy(inboxes = (next.inboxes - SUPERVISOR_PENDING_KEY) + (member.id to pending))
        }

        draft.sourceRequestID?.let { requestID ->
            next = next.markRequest(requestID, AgentRequestStatus.Approved, member.id)
            val requestItem = state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>()
                .firstOrNull { it.requestID == requestID }
            if (requestItem != null && requestItem.requesterMemberID != member.id) {
                next = next.withEnqueued(
                    requestItem.requesterMemberID,
                    GroupEnvelope(
                        id = newID(),
                        senderLabel = "Group",
                        text = "Your request for \"${requestItem.role}\" was approved. ${member.name} (${member.role}) has joined the group.",
                        createdAt = now,
                    ),
                )
            }
        }

        val firstTask = draft.firstTask?.trim()?.ifEmpty { null }
        if (firstTask != null) {
            val alreadyHasIt = next.inboxes[member.id].orEmpty().any { it.text == firstTask && it.isUser }
            if (!alreadyHasIt) {
                next = next.withEnqueued(
                    member.id,
                    GroupEnvelope(
                        id = newID(),
                        senderLabel = draft.firstTaskSender,
                        text = firstTask,
                        isUser = draft.isUserRequest,
                        priority = draft.isUserRequest,
                        createdAt = now,
                    ),
                )
            }
        }
        return scheduleDeliveries(next)
    }

    private fun reducePromptDeliveryFinished(
        state: State,
        memberID: String,
        envelopes: List<GroupEnvelope>,
        result: Result<String>,
    ): Reduced<State, Action> {
        val member = state.members.firstOrNull { it.id == memberID && it.isActive }
            ?: return Reduced(state.copy(inFlightDeliveries = state.inFlightDeliveries - memberID))
        val withoutFlight = state.inFlightDeliveries - memberID
        val messageID = result.getOrNull()
        if (messageID != null) {
            val members = state.members.map {
                if (it.id == memberID) {
                    it.copy(
                        status = AgentGroupMemberStatus.Working,
                        hasReceivedBootstrap = true,
                        currentTask = envelopes.firstOrNull()?.text?.lineSequence()?.firstOrNull()?.take(120),
                    )
                } else it
            }
            val next = state.copy(
                members = members,
                inFlightDeliveries = withoutFlight,
                activeTurns = state.activeTurns + (memberID to ActiveMemberTurn(anchorMessageID = messageID)),
                deliveryAttempts = state.deliveryAttempts - memberID,
            )
            return scheduleDeliveries(next)
        }

        val attempt = (state.deliveryAttempts[memberID] ?: 0) + 1
        val existingInbox = state.inboxes[memberID].orEmpty()
        val restored = envelopes + existingInbox.filter { existing -> envelopes.none { it.id == existing.id } }
        val members = state.members.map {
            if (it.id == memberID) it.copy(status = AgentGroupMemberStatus.Idle) else it
        }
        var next = state.copy(
            members = members,
            inboxes = state.inboxes + (memberID to restored),
            inFlightDeliveries = withoutFlight,
            deliveryAttempts = state.deliveryAttempts + (memberID to attempt),
        )
        AppLog.network.notice { "group prompt delivery failed (attempt $attempt) for member $memberID" }
        if (attempt < MAX_DELIVERY_ATTEMPTS) {
            val clock = dependency(Clock)
            val retry = Effect.run<Action> { send ->
                clock.sleep((2 * attempt).seconds)
                send(Action.DeliveryRetryElapsed(memberID))
            }.cancellable(CancelID.DeliveryRetry(memberID), cancelInFlight = true)
            return Reduced(next, retry)
        }
        next = next.withNotice(SystemNoticeKind.DeliveryFailed, member.name)
        return Reduced(next)
    }

    internal fun scheduleDeliveries(state: State): Reduced<State, Action> {
        var next = state
        val effects = mutableListOf<Effect<Action>>()
        val runtime = dependency(AgentGroupRuntimeClient)
        val server = state.server
        var busyCount = state.activeMembers.count {
            it.status == AgentGroupMemberStatus.Working || it.id in state.activeTurns || it.id in state.inFlightDeliveries
        }

        val ordered = state.activeMembers.sortedWith(
            compareByDescending<AgentGroupMember> { member ->
                next.inboxes[member.id].orEmpty().any { it.isUser }
            }.thenByDescending { it.isSupervisor }.thenBy { state.members.indexOfFirst { m -> m.id == it.id } },
        )

        for (member in ordered) {
            if (!member.isActive) continue
            if (member.id in next.inFlightDeliveries) continue
            if ((next.deliveryAttempts[member.id] ?: 0) >= MAX_DELIVERY_ATTEMPTS) continue
            val inbox = next.inboxes[member.id].orEmpty()
            if (inbox.isEmpty()) continue

            val isBusy = member.status == AgentGroupMemberStatus.Working || member.id in next.activeTurns
            val batch: List<GroupEnvelope>
            val startsNewRun: Boolean

            if (isBusy) {
                val userMessages = inbox.filter { it.isUser }.take(MAX_BATCH_SIZE)
                if (userMessages.isEmpty()) continue
                batch = userMessages
                startsNewRun = false
            } else {
                if (next.group.isPaused) continue
                val eligible = if (next.group.isFinished) inbox.filter { it.isUser } else inbox
                if (eligible.isEmpty()) continue
                val hasUser = eligible.any { it.isUser }
                if (next.budgetPaused && !hasUser && eligible.none { it.priority }) continue
                if (!next.budgetPaused && !hasUser && eligible.none { it.priority } && next.turnsUsed >= next.group.maxTurnsPerGoal) {
                    next = next.triggerBudgetPause()
                    continue
                }
                if (busyCount >= next.group.maxConcurrentRuns && !(hasUser && member.isSupervisor)) continue
                batch = eligible.take(MAX_BATCH_SIZE)
                startsNewRun = true
            }

            val remaining = inbox.filterNot { env -> batch.any { it.id == env.id } }
            next = next.copy(
                inboxes = if (remaining.isEmpty()) next.inboxes - member.id else next.inboxes + (member.id to remaining),
                inFlightDeliveries = next.inFlightDeliveries + member.id,
                turnsUsed = if (startsNewRun && batch.none { it.isUser || it.priority }) next.turnsUsed + 1 else next.turnsUsed,
            )
            if (startsNewRun) busyCount += 1

            val promptText = GroupPrompts.deliveryPrompt(
                group = next.group,
                member = member,
                roster = next.activeMembers,
                envelopes = batch,
                recentTimeline = next.timeline,
                memberNamesByID = next.members.associate { it.id to it.name },
            )
            val memberSessionID = member.sessionID
            val capturedBatch = batch
            val capturedMemberID = member.id
            val effect = Effect.run<Action>(
                onError = { error, send ->
                    if (error is CancellationException) throw error
                    send(Action.PromptDeliveryFinished(capturedMemberID, capturedBatch, Result.failure(error)))
                },
            ) { send ->
                val messageID = runtime.sendPrompt(server, memberSessionID, promptText, OpenCodeDelivery.Steer)
                send(Action.PromptDeliveryFinished(capturedMemberID, capturedBatch, Result.success(messageID)))
            }.cancellable(CancelID.Delivery(member.id), cancelInFlight = false)
            effects += effect
        }
        return Reduced(next, Effect.merge(effects))
    }

    internal fun memberSpawnEffect(state: State, draft: MemberSpawnDraft, toolCall: GroupToolCall?): Effect<Action> {
        val runtime = dependency(AgentGroupRuntimeClient)
        val groupTools = dependency(GroupToolsClient)
        val server = state.server
        val directory = state.group.directory
        val parentSessionID = state.supervisor?.sessionID
        return Effect.run<Action> { send ->
            try {
                val session = runtime.createMemberSession(server, directory, parentSessionID, "${draft.name} • ${draft.role}")
                val model = draft.model
                if (model != null) {
                    try { runtime.switchModel(server, session.id, model) } catch (_: Exception) {
                        AppLog.network.notice { "group member model override failed" }
                    }
                }
                try {
                    runtime.renameSession(server, session.id, "${draft.name} • ${draft.role}")
                } catch (_: Exception) {
                    AppLog.network.notice { "group member rename failed" }
                }
                if (toolCall != null) {
                    groupTools.reply(toolCall, GroupToolsProtocol.textResult("Added ${draft.name} (${draft.role}) to the group."))
                }
                send(Action.MemberSessionCreated(draft, Result.success(session)))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                AppLog.network.notice { "group member session creation failed: ${logName(error)}" }
                if (toolCall != null) {
                    groupTools.reply(
                        toolCall,
                        GroupToolsProtocol.textResult("Couldn't create the agent's session right now (${logName(error)}).", isError = true),
                    )
                }
                send(Action.MemberSessionCreated(draft, Result.failure(error)))
            }
        }
    }

    internal fun uniqueHumanName(state: State, suggested: String?, role: String): String {
        val cleaned = suggested?.trim()?.take(30)?.filter { it.isLetterOrDigit() || it == ' ' }?.trim()
        if (!cleaned.isNullOrEmpty() && state.memberByName(cleaned) == null && cleaned.lowercase() !in state.reservedNames) {
            return cleaned
        }
        val used = state.members.map { it.name.lowercase() }.toSet() + state.reservedNames
        HUMAN_NAME_POOL.firstOrNull { it.lowercase() !in used }?.let { return it }
        var index = 2
        val base = cleaned?.ifEmpty { null } ?: role.filter { it.isLetterOrDigit() }.take(10).ifEmpty { "Agent" }
        while ("$base $index".lowercase() in used) index += 1
        return "$base $index"
    }

    internal fun nextColorIndex(state: State): Int = (state.members.size + state.reservedNames.size) % 8

    internal fun refreshRequestsEffect(state: State): Effect<Action> {
        val ids = state.groupSessionIDs.toList()
        if (ids.isEmpty()) return Effect.none()
        val runtime = dependency(AgentGroupRuntimeClient)
        val server = state.server
        val directory = state.group.directory
        return Effect.run<Action>(
            onError = { _, _ -> },
        ) { send ->
            try {
                val pending = runtime.familyPendingRequests(server, ids, directory)
                send(Action.RequestsLoaded(pending.permissions, pending.forms))
            } catch (_: Exception) {
                AppLog.network.info { "group pending requests read skipped" }
            }
        }.cancellable(CancelID.RequestsRefresh, cancelInFlight = true)
    }

    private fun reconcileActivityEffect(state: State): Effect<Action> {
        val members = state.activeMembers
        if (members.isEmpty()) return Effect.none()
        val runtime = dependency(AgentGroupRuntimeClient)
        val server = state.server
        return Effect.run<Action>(
            onError = { _, _ -> },
        ) { send ->
            val active = mutableMapOf<String, Boolean>()
            for (member in members) {
                try {
                    active[member.sessionID] = runtime.isSessionActive(server, member.sessionID)
                } catch (_: Exception) {
                    // Leave unknown sessions as they are.
                }
            }
            send(Action.ActivityReconciled(active))
        }.cancellable(CancelID.ActivityReconcile, cancelInFlight = true)
    }

    private fun persistEffect(state: State): Effect<Action> {
        val store = dependency(AgentGroupStoreClient)
        val snapshot = state.snapshot()
        return Effect.run<Action>(
            onError = { error, _ -> AppLog.app.notice { "group snapshot save failed: ${logName(error)}" } },
        ) {
            store.save(snapshot)
        }.cancellable(CancelID.Persist, cancelInFlight = true)
    }

    internal fun State.withTimeline(item: AgentGroupTimelineItem): State {
        val updated = timeline + item
        val trimmed = if (updated.size > MAX_TIMELINE_ITEMS) updated.takeLast(MAX_TIMELINE_ITEMS) else updated
        return copy(timeline = trimmed, group = group.copy(updatedAt = now()))
    }

    internal fun State.withEnqueued(memberKey: String, envelope: GroupEnvelope): State {
        val current = inboxes[memberKey].orEmpty()
        val combined = current + envelope
        val trimmed = if (combined.size <= MAX_INBOX_SIZE) combined
        else {
            val overflow = combined.size - MAX_INBOX_SIZE
            val removable = combined.filterNot { it.isUser }.take(overflow).map { it.id }.toSet()
            val remaining = combined.filterNot { it.id in removable }
            if (remaining.size > MAX_INBOX_SIZE) remaining.takeLast(MAX_INBOX_SIZE) else remaining
        }
        return copy(inboxes = inboxes + (memberKey to trimmed))
    }

    internal fun State.withNotice(kind: SystemNoticeKind, vararg args: Any): State =
        withTimeline(
            AgentGroupTimelineItem.SystemNotice(
                id = newID(),
                kind = kind,
                args = args.map { it.toString() },
                createdAt = now(),
            ),
        )

    internal fun State.markRequest(
        requestID: String,
        status: AgentRequestStatus,
        resolvedMemberID: String?,
    ): State {
        val now = now()
        val updated = timeline.map { entry ->
            if (entry is AgentGroupTimelineItem.AgentRequestItem && entry.requestID == requestID) {
                entry.copy(status = status, resolvedMemberID = resolvedMemberID ?: entry.resolvedMemberID, updatedAt = now)
            } else entry
        }
        return copy(timeline = updated)
    }

    internal fun State.triggerBudgetPause(): State {
        var next = copy(budgetPaused = true).withNotice(SystemNoticeKind.BudgetPause, group.maxTurnsPerGoal.toString())
        next.supervisor?.let { supervisor ->
            next = next.withEnqueued(
                supervisor.id,
                GroupEnvelope(
                    id = newID(),
                    senderLabel = "System",
                    text = "Autonomous turn budget (${group.maxTurnsPerGoal}) is reached and member-to-member turns are paused. Summarize progress for the user in a short group_say and ask what they want next.",
                    priority = true,
                    createdAt = now(),
                ),
            )
        }
        return next
    }

    internal fun now(): Instant = dependency(DateClient).now()
    internal fun newID(): String = dependency(UuidClient).next().toString()

    private fun socketBackoff(failures: Int): kotlin.time.Duration {
        val step = minOf(failures, 5)
        return (500L * (1L shl step)).milliseconds
    }

    private fun logName(error: Throwable): String =
        (error as? OpenCodeClientError)?.logSummary ?: error.javaClass.simpleName

    companion object {
        const val SUPERVISOR_PENDING_KEY = "__supervisor_pending__"
        const val MAX_TIMELINE_ITEMS = 500
        const val MAX_INBOX_SIZE = 50
        const val MAX_BATCH_SIZE = 10
        const val MAX_DELIVERY_ATTEMPTS = 3

        internal val HUMAN_NAME_POOL = listOf(
            "Ali", "Sana", "Hamza", "Ayesha", "Bilal", "Hira", "Zaid", "Mariam",
            "Usman", "Zara", "Hassan", "Noor", "Daniyal", "Sara", "Tariq", "Fatima",
        )
    }
}
