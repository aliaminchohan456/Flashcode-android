package ai.opencode.feature.session.group

import ai.opencode.core.dependencies.dependency
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.server.group.AgentGroupAutonomy
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupMemberKind
import ai.opencode.server.group.AgentGroupMemberStatus
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.group.AgentRequestStatus
import ai.opencode.server.group.GroupEnvelope
import ai.opencode.server.group.GroupTool
import ai.opencode.server.group.GroupToolCall
import ai.opencode.server.group.GroupToolsClient
import ai.opencode.server.group.GroupToolsProtocol

internal fun AgentGroupFeature.reduceGroupToolCall(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    val caller = state.memberBySessionID(call.sessionID)
        ?: return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("This session is not a member of this AI Agent Group.", isError = true),
            ),
        )
    return when (call.tool) {
        GroupTool.members -> reduceMembersTool(call, state)
        GroupTool.say -> reduceSayTool(state, call, caller)
        GroupTool.request_agent -> reduceRequestAgentTool(state, call, caller)
        GroupTool.spawn_agent -> reduceSpawnAgentTool(state, call, caller)
        GroupTool.finish -> reduceFinishTool(state, call, caller)
    }
}

private fun AgentGroupFeature.replyToolEffect(
    call: GroupToolCall,
    result: ai.opencode.server.clienttools.ClientToolResult,
): Effect<AgentGroupFeature.Action> {
    val client = dependency(GroupToolsClient)
    return Effect.run<AgentGroupFeature.Action> {
        client.reply(call, result)
    }
}

private fun reduceMembersTool(
    call: GroupToolCall,
    state: AgentGroupFeature.State,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    val active = state.activeMembers.sortedWith(compareByDescending<AgentGroupMember> { it.isSupervisor }.thenBy { it.joinedAt })
    val lines = active.joinToString("\n") { member ->
        val status = when (member.status) {
            AgentGroupMemberStatus.Idle -> "idle"
            AgentGroupMemberStatus.Working -> "working"
            AgentGroupMemberStatus.WaitingApproval -> "waiting for user permission"
            AgentGroupMemberStatus.Removed -> "removed"
        }
        val task = member.currentTask?.take(100)?.let { " — current task: $it" }.orEmpty()
        "- ${member.name} (${member.role}${if (member.isSupervisor) ", Supervisor" else ""}): $status$task"
    }
    val text = if (lines.isEmpty()) "No active members." else "Active group members:\n$lines"
    val client = dependency(GroupToolsClient)
    return Reduced(
        state,
        Effect.run<AgentGroupFeature.Action> { client.reply(call, GroupToolsProtocol.textResult(text)) },
    )
}

private fun AgentGroupFeature.reduceSayTool(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
    sender: AgentGroupMember,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    val message = call.stringArg("message")?.take(MAX_MESSAGE_CHARS)
    if (message.isNullOrBlank()) {
        return Reduced(state, replyToolEffect(call, GroupToolsProtocol.textResult("`message` must be non-empty.", isError = true)))
    }
    if (GroupPrompts.isSilentReply(message)) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("Don't send NO_REPLY with group_say. If nothing needs saying, just reply NO_REPLY as plain text without tools.", isError = true),
            ),
        )
    }

    val toRaw = call.stringListArg("to")
    val allRequested = toRaw.any { it.equals("all", ignoreCase = true) || it == "*" }
    val explicitTargets = toRaw
        .filterNot { it.equals("all", ignoreCase = true) || it == "*" }
        .mapNotNull { state.memberByName(it) }
    val mentionTargets = GroupPrompts.extractMentionNames(message).mapNotNull { state.memberByName(it) }
    val targets = (if (allRequested) state.activeMembers else explicitTargets + mentionTargets)
        .distinctBy { it.id }
        .filter { it.id != sender.id }

    val now = now()
    var next = state.withTimeline(
        AgentGroupTimelineItem.AgentText(
            id = newID(),
            memberID = sender.id,
            text = message,
            toMemberIDs = targets.map { it.id },
            createdAt = now,
        ),
    )
    val currentTurn = next.activeTurns[sender.id]
    if (currentTurn != null) {
        next = next.copy(activeTurns = next.activeTurns + (sender.id to currentTurn.copy(spokeViaTool = true)))
    }
    val envelope = GroupEnvelope(
        id = newID(),
        senderLabel = GroupPrompts.senderLabelFor(sender),
        text = message,
        isUser = false,
        priority = false,
        createdAt = now,
    )
    for (target in targets) {
        next = next.withEnqueued(target.id, envelope)
    }

    val scheduled = scheduleDeliveries(next)
    val reply = replyToolEffect(call, GroupToolsProtocol.textResult("Posted to the group."))
    return Reduced(scheduled.state, Effect.merge(reply, scheduled.effect))
}

private fun AgentGroupFeature.reduceRequestAgentTool(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
    sender: AgentGroupMember,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    if (sender.isSupervisor) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("You are the Supervisor. Add agents directly with group_spawn_agent.", isError = true),
            ),
        )
    }
    val role = call.stringArg("role")?.take(80)
    val reason = call.stringArg("reason")?.take(2000)
    val suggestedName = call.stringArg("name")?.take(30)?.filter { it.isLetterOrDigit() || it == ' ' }?.trim()?.ifEmpty { null }
    if (role.isNullOrBlank() || reason.isNullOrBlank()) {
        return Reduced(
            state,
            replyToolEffect(call, GroupToolsProtocol.textResult("Both `role` and `reason` are required.", isError = true)),
        )
    }
    if (state.activeMembers.size + state.reservedNames.size >= state.group.maxMembers) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult(
                    "This group is already at its limit of ${state.group.maxMembers} members. Solve the task with the current team.",
                    isError = true,
                ),
            ),
        )
    }
    val alreadyOpen = state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>().any {
        (it.status == AgentRequestStatus.PendingUser || it.status == AgentRequestStatus.PendingSupervisor) &&
            it.role.equals(role, ignoreCase = true)
    }
    if (alreadyOpen) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("A request for a similar role is already pending. Don't request it twice; continue with what you can."),
            ),
        )
    }

    val requestID = newID()
    val now = now()
    val status = if (state.group.autonomy == AgentGroupAutonomy.ApproveNewAgents) {
        AgentRequestStatus.PendingUser
    } else {
        AgentRequestStatus.PendingSupervisor
    }
    val item = AgentGroupTimelineItem.AgentRequestItem(
        id = newID(),
        requestID = requestID,
        requesterMemberID = sender.id,
        role = role,
        reason = reason,
        suggestedName = suggestedName,
        status = status,
        createdAt = now,
        updatedAt = now,
    )
    val withCard = state.withTimeline(item)

    if (status == AgentRequestStatus.PendingUser) {
        return Reduced(
            withCard,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("Your request was posted in the group for the user to approve. Continue with any work you can do meanwhile."),
            ),
        )
    }

    var next = withCard
    val supervisorKey = next.supervisor?.id ?: AgentGroupFeature.SUPERVISOR_PENDING_KEY
    next = next.withEnqueued(
        supervisorKey,
        GroupEnvelope(
            id = newID(),
            senderLabel = GroupPrompts.senderLabelFor(sender),
            text = buildString {
                append("Agent request: \"$role\". Reason: $reason.")
                if (suggestedName != null) append(" Suggested name: $suggestedName.")
                append(" Use group_spawn_agent to add them (brief them well in first_task), or group_say to explain why the current team will handle it.")
            },
            priority = true,
            createdAt = now,
        ),
    )
    val scheduled = scheduleDeliveries(next)
    return Reduced(
        scheduled.state,
        Effect.merge(replyToolEffect(call, GroupToolsProtocol.textResult("Request sent to the Supervisor.")), scheduled.effect),
    )
}

private fun AgentGroupFeature.reduceSpawnAgentTool(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
    caller: AgentGroupMember,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    if (!caller.isSupervisor) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult(
                    "Only the Supervisor can add agents with group_spawn_agent. Call group_request_agent instead if you need a specialist.",
                    isError = true,
                ),
            ),
        )
    }
    val name = call.stringArg("name")?.take(40)
    val role = call.stringArg("role")?.take(80)
    val instructions = call.stringArg("instructions")?.take(5000)
    if (name.isNullOrBlank() || role.isNullOrBlank() || instructions.isNullOrBlank() || '\n' in name) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("Single-line `name`, `role` and non-empty `instructions` are required.", isError = true),
            ),
        )
    }
    if (name.equals("Supervisor", ignoreCase = true) || state.memberByName(name) != null || name.lowercase() in state.reservedNames) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("\"$name\" is already taken in this group. Use a different human name.", isError = true),
            ),
        )
    }
    if (state.activeMembers.size + state.reservedNames.size >= state.group.maxMembers) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult(
                    "Cannot add more members: group is at its limit of ${state.group.maxMembers} members. Reuse existing teammates.",
                    isError = true,
                ),
            ),
        )
    }

    val matchingRequest = state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>()
        .firstOrNull {
            (it.status == AgentRequestStatus.PendingSupervisor || it.status == AgentRequestStatus.PendingUser) &&
                it.suggestedName?.equals(name, ignoreCase = true) == true
        } ?: state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>()
        .firstOrNull {
            (it.status == AgentRequestStatus.PendingSupervisor || it.status == AgentRequestStatus.PendingUser) &&
                it.role.equals(role, ignoreCase = true)
        }

    val draft = AgentGroupFeature.MemberSpawnDraft(
        spawnKey = newID(),
        name = name,
        role = role,
        instructions = instructions,
        kind = AgentGroupMemberKind.Member,
        model = call.modelArg("model") ?: state.group.defaultModel,
        firstTask = call.stringArg("first_task")?.take(4000)
            ?: "You just joined the group. Review your mission and the goal, then share one short update with group_say and coordinate with the Supervisor.",
        firstTaskSender = GroupPrompts.senderLabelFor(caller),
        isUserRequest = false,
        colorIndex = nextColorIndex(state),
        sourceRequestID = matchingRequest?.requestID,
    )
    val next = state.copy(reservedNames = state.reservedNames + name.lowercase())
    return Reduced(next, memberSpawnEffect(state, draft, call))
}

private fun AgentGroupFeature.reduceFinishTool(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
    caller: AgentGroupMember,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    if (!caller.isSupervisor) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("Only the Supervisor can call group_finish.", isError = true),
            ),
        )
    }
    val summary = call.stringArg("summary")?.take(MAX_MESSAGE_CHARS)
    if (summary.isNullOrBlank()) {
        return Reduced(state, replyToolEffect(call, GroupToolsProtocol.textResult("`summary` is required.", isError = true)))
    }
    val now = now()
    val keptInboxes = state.inboxes.mapValues { (_, list) -> list.filter { it.isUser } }.filterValues { it.isNotEmpty() }
    val activeTurns = state.activeTurns[caller.id]?.let { turn ->
        mapOf(caller.id to turn.copy(spokeViaTool = true))
    }.orEmpty()
    var next = state.copy(
        group = state.group.copy(isFinished = true, updatedAt = now),
        inboxes = keptInboxes,
        activeTurns = activeTurns,
        budgetPaused = false,
    ).withTimeline(
        AgentGroupTimelineItem.AgentText(
            id = newID(),
            memberID = caller.id,
            text = summary,
            createdAt = now,
        ),
    )
    next = next.withNotice(ai.opencode.server.group.SystemNoticeKind.Finished)
    val scheduled = scheduleDeliveries(next)
    return Reduced(
        scheduled.state,
        Effect.merge(replyToolEffect(call, GroupToolsProtocol.textResult("Group marked finished.")), scheduled.effect),
    )
}

private const val MAX_MESSAGE_CHARS = 8000
