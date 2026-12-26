package ai.opencode.feature.session.group

import ai.opencode.core.dependencies.dependency
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.server.group.AgentDirectMessage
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
import ai.opencode.server.group.dmThreadKey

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
        GroupTool.dm -> reduceDmTool(state, call, caller)
        GroupTool.request_agent -> reduceRequestAgentTool(state, call, caller)
        GroupTool.spawn_agent -> reduceSpawnAgentTool(state, call, caller)
        GroupTool.spawn_team -> reduceSpawnTeamTool(state, call, caller)
        GroupTool.send_image -> reduceSendImageTool(state, call, caller)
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
    val candidates = (if (allRequested) state.activeMembers else explicitTargets + mentionTargets)
        .distinctBy { it.id }
        .filter { it.id != sender.id }
    // Turn-taking: one message wakes at most ONE next speaker (never the whole room at once).
    val targets = if (allRequested && explicitTargets.isEmpty() && mentionTargets.isEmpty()) {
        listOfNotNull(candidates.minByOrNull { member -> state.lastDeliveredAt[member.id] ?: kotlin.time.Duration.ZERO })
    } else {
        candidates.take(1)
    }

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
        isBroadcast = allRequested,
    )
    for (target in targets) {
        next = next.withEnqueued(target.id, envelope)
    }
    if (targets.isNotEmpty()) next = next.copy(isPacing = true)

    val scheduled = scheduleDeliveries(next)
    val reply = replyToolEffect(call, GroupToolsProtocol.textResult("Posted to the group."))
    return Reduced(scheduled.state, Effect.merge(reply, scheduled.effect))
}

private fun AgentGroupFeature.reduceDmTool(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
    sender: AgentGroupMember,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    val toName = call.stringArg("to")?.removePrefix("@")?.trim()
    val message = call.stringArg("message")?.replace("\uFFFD", "")?.trim()?.take(MAX_DM_CHARS)
    val recipient = toName?.let { state.memberByName(it) }?.takeIf { it.id != sender.id }
    if (recipient == null) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("Name ONE other group member in `to` (exactly one person for a private message).", isError = true),
            ),
        )
    }
    if (message.isNullOrEmpty()) {
        return Reduced(state, replyToolEffect(call, GroupToolsProtocol.textResult("`message` must be non-empty.", isError = true)))
    }
    if (GroupPrompts.isSilentReply(message)) {
        return Reduced(
            state,
            replyToolEffect(call, GroupToolsProtocol.textResult("Don't send NO_REPLY as a private message.", isError = true)),
        )
    }

    val now = now()
    val key = dmThreadKey(sender.id, recipient.id)
    val direct = AgentDirectMessage(id = newID(), fromMemberID = sender.id, text = message, createdAt = now)
    val thread = (state.dmThreads[key].orEmpty() + direct).takeLast(AgentGroupFeature.MAX_DM_THREAD_MESSAGES)
    val currentTurn = state.activeTurns[sender.id]
    var next = state.copy(
        dmThreads = state.dmThreads + (key to thread),
        activeTurns = if (currentTurn != null) state.activeTurns + (sender.id to currentTurn.copy(spokeViaTool = true)) else state.activeTurns,
    ).withEnqueued(
        recipient.id,
        GroupEnvelope(
            id = newID(),
            senderLabel = sender.name,
            text = message,
            createdAt = now,
            isDm = true,
            dmFromMemberID = sender.id,
        ),
    )
    next = next.copy(isPacing = true)
    val scheduled = scheduleDeliveries(next)
    val reply = replyToolEffect(call, GroupToolsProtocol.textResult("Sent private message to ${recipient.name}."))
    return Reduced(scheduled.state, Effect.merge(reply, scheduled.effect))
}

private const val MAX_DM_CHARS = 2000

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

private fun AgentGroupFeature.reduceSpawnTeamTool(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
    caller: AgentGroupMember,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    if (!caller.isSupervisor) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("Only the Supervisor can create a team with group_spawn_team.", isError = true),
            ),
        )
    }
    val rawItems = call.objectListArg("members")
    if (rawItems.isEmpty() || rawItems.size > 6) {
        return Reduced(
            state,
            replyToolEffect(call, GroupToolsProtocol.textResult("`members` must contain between 1 and 6 teammates.", isError = true)),
        )
    }

    val usedLower = (state.members.map { it.name.lowercase() } + state.reservedNames + "supervisor").toMutableSet()
    val drafts = mutableListOf<AgentGroupFeature.MemberSpawnDraft>()
    for ((index, item) in rawItems.withIndex()) {
        val obj = call.copy(arguments = item)
        val name = obj.stringArg("name")?.take(40)
        val role = obj.stringArg("role")?.take(80)
        val instructions = obj.stringArg("instructions")?.take(5000)
        if (name.isNullOrBlank() || role.isNullOrBlank() || instructions.isNullOrBlank() || '\n' in name) {
            return Reduced(
                state,
                replyToolEffect(
                    call,
                    GroupToolsProtocol.textResult("Each member needs single-line `name`, `role` and non-empty `instructions` (invalid entry #${index + 1}).", isError = true),
                ),
            )
        }
        if (name.lowercase() in usedLower) {
            return Reduced(
                state,
                replyToolEffect(
                    call,
                    GroupToolsProtocol.textResult("\"$name\" is already in the group or repeated in this batch. Give each teammate a distinct name.", isError = true),
                ),
            )
        }
        usedLower += name.lowercase()
        val matchingRequest = state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>()
            .firstOrNull {
                (it.status == AgentRequestStatus.PendingSupervisor || it.status == AgentRequestStatus.PendingUser) &&
                    (it.suggestedName?.equals(name, ignoreCase = true) == true || it.role.equals(role, ignoreCase = true))
            }
        drafts += AgentGroupFeature.MemberSpawnDraft(
            spawnKey = newID(),
            name = name,
            role = role,
            instructions = instructions,
            kind = AgentGroupMemberKind.Member,
            model = obj.modelArg("model") ?: state.group.defaultModel,
            firstTask = obj.stringArg("first_task")?.take(4000),
            firstTaskSender = GroupPrompts.senderLabelFor(caller),
            isUserRequest = false,
            colorIndex = (state.members.size + drafts.size) % 8,
            sourceRequestID = matchingRequest?.requestID,
            introKickoff = true,
        )
    }

    if (state.activeMembers.size + state.reservedNames.size + drafts.size > state.group.maxMembers) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult(
                    "Group would exceed its limit of ${state.group.maxMembers} members. Add fewer teammates.",
                    isError = true,
                ),
            ),
        )
    }

    val next = state.copy(reservedNames = state.reservedNames + drafts.map { it.name.lowercase() })
    return Reduced(next, teamSpawnEffect(state, drafts, call))
}

private fun AgentGroupFeature.reduceSendImageTool(
    state: AgentGroupFeature.State,
    call: GroupToolCall,
    caller: AgentGroupMember,
): Reduced<AgentGroupFeature.State, AgentGroupFeature.Action> {
    val caption = call.stringArg("caption")?.take(600)
    val websiteUrl = call.stringArg("website_url")
    val imagePath = call.stringArg("image_path")
    if (websiteUrl.isNullOrBlank() && imagePath.isNullOrBlank()) {
        return Reduced(
            state,
            replyToolEffect(
                call,
                GroupToolsProtocol.textResult("Pass `website_url` (HTML file path or http URL) to screenshot, or `image_path` to share an image file.", isError = true),
            ),
        )
    }

    val imageClient = dependency(ai.opencode.server.group.AgentGroupImageClient)
    val groupTools = dependency(GroupToolsClient)
    val groupID = state.group.id
    val directory = state.group.directory
    val memberID = caller.id
    val memberName = caller.name

    val effect = Effect.run<AgentGroupFeature.Action>(
        onError = { error, send ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            send(AgentGroupFeature.Action.AgentImageShareFailed(memberID))
        },
    ) { send ->
        try {
            val saved = if (!websiteUrl.isNullOrBlank()) {
                imageClient.captureWebsite(websiteUrl, groupID, directory)
            } else {
                imageClient.importImageFile(imagePath!!, groupID)
            }
            groupTools.reply(call, GroupToolsProtocol.textResult("Posted the image/screenshot to the group chat."))
            send(AgentGroupFeature.Action.AgentImagePosted(memberID, saved, caption))
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            val reason = (error.message ?: "capture failed").take(200)
            try {
                groupTools.reply(call, GroupToolsProtocol.textResult("Couldn't post screenshot: $reason", isError = true))
            } catch (_: Exception) {
            }
            send(AgentGroupFeature.Action.AgentImageShareFailed(memberID))
        }
    }
    return Reduced(state, effect)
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
