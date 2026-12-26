package ai.opencode.feature.session.group

import ai.opencode.core.dependencies.Clock
import ai.opencode.core.dependencies.DateClient
import ai.opencode.core.dependencies.ImmediateClock
import ai.opencode.core.dependencies.TestClock
import ai.opencode.core.dependencies.UuidClient
import ai.opencode.core.store.TestStore
import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.OpenCodeServerEvent
import ai.opencode.server.clienttools.ClientToolResult
import ai.opencode.server.clienttools.JsonRpcID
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
import ai.opencode.server.group.GroupTool
import ai.opencode.server.group.GroupToolCall
import ai.opencode.server.group.GroupToolsClient
import ai.opencode.server.group.GroupToolsEvent
import ai.opencode.server.group.SystemNoticeKind
import ai.opencode.server.model.OpenCodeDelivery
import ai.opencode.server.model.OpenCodePendingRequests
import ai.opencode.server.model.OpenCodePermissionReply
import ai.opencode.server.model.OpenCodePermissionRequest
import ai.opencode.server.model.OpenCodeSession
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

class AgentGroupFeatureTests {
    @get:Rule val isolation = TestIsolationRule()

    private val baseTime = Instant.ofEpochMilli(1_700_000_000_000)
    private val server = OpenCodeServer(url = "http://localhost:4099", username = "", password = "")
    private val connection = UUID.fromString("00000000-0000-0000-0000-0000000000bb")

    private class FakeBackend {
        val replies = mutableListOf<Pair<GroupToolCall, ClientToolResult>>()
        val sentPrompts = mutableListOf<Triple<String, String, OpenCodeDelivery>>()
        val createdSessions = mutableListOf<OpenCodeSession>()
        val interrupted = mutableListOf<String>()
        val archived = mutableListOf<String>()
        val savedSnapshots = mutableListOf<AgentGroupSnapshot>()
        val fallbackReplies = mutableMapOf<String, String?>()
        var failNextSends = 0
        private var sessionCounter = 0
        private var messageCounter = 0
        var pending = OpenCodePendingRequests(emptyList())
        val socketFlow = MutableSharedFlow<GroupToolsEvent>()
        val eventFlow = MutableSharedFlow<OpenCodeServerEvent>()

        fun runtime(): AgentGroupRuntimeClient = AgentGroupRuntimeClient(
            createSession = { _, directory, _ ->
                sessionCounter += 1
                OpenCodeSession(
                    id = "ses_$sessionCounter",
                    serverTitle = "Session $sessionCounter",
                    projectID = "proj",
                    directory = directory,
                    updatedAt = Instant.ofEpochMilli(1_700_000_000_000),
                ).also { createdSessions += it }
            },
            archiveSession = { _, sessionID -> archived += sessionID },
            deleteSession = { _, _ -> },
            renameSession = { _, _, _ -> },
            switchModel = { _, _, _ -> },
            sendPrompt = { _, sessionID, text, delivery ->
                if (failNextSends > 0) {
                    failNextSends -= 1
                    throw IllegalStateException("simulated send failure")
                }
                sentPrompts += Triple(sessionID, text, delivery)
                messageCounter += 1
                "msg_$messageCounter"
            },
            interrupt = { _, sessionID -> interrupted += sessionID; true },
            assistantReply = { _, sessionID, _ -> fallbackReplies[sessionID] },
            isSessionActive = { _, _ -> false },
            familyPendingRequests = { _, _, _ -> pending },
            replyPermission = { _, _, requestID, _, _ ->
                pending = pending.copy(permissions = pending.permissions.filterNot { it.id == requestID })
            },
            events = { eventFlow },
        )
    }

    private fun group(
        autonomy: AgentGroupAutonomy = AgentGroupAutonomy.ApproveNewAgents,
        maxMembers: Int = 8,
        maxTurns: Int = 40,
        maxConcurrent: Int = 3,
    ) = AgentGroup(
        id = "grp_1",
        serverPersistenceID = server.persistenceID,
        title = "Alarm App",
        directory = "/work/alarm",
        originalRequest = "Aik alarm android app bna do",
        autonomy = autonomy,
        maxMembers = maxMembers,
        maxTurnsPerGoal = maxTurns,
        maxConcurrentRuns = maxConcurrent,
        createdAt = baseTime,
        updatedAt = baseTime,
    )

    private fun member(
        id: String,
        name: String,
        role: String,
        sessionID: String,
        kind: AgentGroupMemberKind = AgentGroupMemberKind.Member,
        status: AgentGroupMemberStatus = AgentGroupMemberStatus.Idle,
    ) = AgentGroupMember(
        id = id,
        name = name,
        role = role,
        kind = kind,
        instructions = "Own $role work",
        sessionID = sessionID,
        colorIndex = 1,
        status = status,
        hasReceivedBootstrap = true,
        joinedAt = baseTime,
    )

    private fun supervisor() = member("m_sup", "Supervisor", "Group Supervisor", "ses_sup", AgentGroupMemberKind.Supervisor)
    private fun ali() = member("m_ali", "Ali", "Android Developer", "ses_ali")
    private fun sana() = member("m_sana", "Sana", "UI Designer", "ses_sana")

    private fun baseState(group: AgentGroup = group()): AgentGroupFeature.State = AgentGroupFeature.State(
        server = server,
        group = group,
        members = listOf(supervisor(), ali(), sana()),
        socketStatus = AgentGroupFeature.SocketStatus.Attached,
    )

    private fun store(
        initial: AgentGroupFeature.State,
        backend: FakeBackend,
        clock: Clock = TestClock(),
        scope: kotlinx.coroutines.CoroutineScope,
    ) = TestStore(initial, AgentGroupFeature(), scope) {
        this[DateClient] = DateClient { baseTime }
        this[UuidClient] = UuidClient.incrementing()
        this[Clock] = clock
        this[GroupToolsClient] = GroupToolsClient(
            connect = { backend.socketFlow },
            reply = { call, result ->
                backend.replies += (call to result)
                true
            },
        )
        this[AgentGroupRuntimeClient] = backend.runtime()
        this[AgentGroupStoreClient] = AgentGroupStoreClient(
            save = { backend.savedSnapshots += it },
            load = { null },
            list = { emptyList() },
            remove = {},
        )
    }

    private fun toolCall(
        tool: GroupTool,
        sessionID: String?,
        id: Long = 1L,
        arguments: JsonObject = JsonObject(emptyMap()),
    ) = GroupToolCall(
        connection = connection,
        id = JsonRpcID.Number(id),
        tool = tool,
        sessionID = sessionID,
        arguments = arguments,
    )

    private fun sayArgs(message: String, to: List<String> = emptyList()) = buildJsonObject {
        put("message", message)
        if (to.isNotEmpty()) put("to", buildJsonArray { to.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
    }

    // Tests

    @Test
    fun startedOnFreshGroupCreatesSupervisorAndSendsOriginalGoal() = runTest {
        val backend = FakeBackend()
        val initial = AgentGroupFeature.State.fresh(server, group())
        val store = store(initial, backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.Started)
        store.receive({ it is AgentGroupFeature.Action.MemberSessionCreated }, "MemberSessionCreated")
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "PromptDeliveryFinished")
        store.skipInFlightEffects()
        store.finish()

        val supervisor = store.state.supervisor
        assertNotNull(supervisor)
        assertEquals("ses_1", supervisor!!.sessionID)
        assertTrue(supervisor.hasReceivedBootstrap)
        assertEquals(AgentGroupMemberStatus.Working, supervisor.status)
        assertEquals(1, backend.sentPrompts.size)
        val prompt = backend.sentPrompts.single()
        assertEquals("ses_1", prompt.first)
        assertEquals(OpenCodeDelivery.Steer, prompt.third)
        assertTrue(prompt.second.contains("Aik alarm android app bna do"))
        assertTrue(prompt.second.contains("You are the Supervisor"))
        assertTrue(backend.savedSnapshots.isNotEmpty())
    }

    @Test
    fun sayFromMemberPostsBubbleAndWakesOnlyMentionedRecipient() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_ali", arguments = sayArgs("Layout ready @Sana dekh lo", listOf("Sana")))),
            ),
        )
        store.finish()

        val bubbles = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentText>()
        assertEquals(1, bubbles.size)
        assertEquals("m_ali", bubbles.single().memberID)
        assertEquals(listOf("m_sana"), bubbles.single().toMemberIDs)
        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sana", backend.sentPrompts.single().first)
        assertTrue(backend.sentPrompts.single().second.contains("Layout ready @Sana dekh lo"))
        assertEquals("Posted to the group.", (backend.replies.single().second.content.single() as ClientToolResult.Content.Text).text)
        assertTrue(store.state.inboxes.isEmpty())
    }

    @Test
    fun sayWithoutRecipientsPostsBubbleWithoutWakingAnyone() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_ali", arguments = sayArgs("FYI: dependency update ho gaya"))),
            ),
        )
        store.finish()

        assertEquals(1, store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentText>().size)
        assertTrue(backend.sentPrompts.isEmpty())
    }

    @Test
    fun nonSupervisorCannotSpawnAndUnknownCallerSessionIsRejectedExhaustively() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)

        val spawnArgs = buildJsonObject {
            put("name", "Zaid")
            put("role", "QA")
            put("instructions", "Test app")
        }
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.spawn_agent, "ses_ali", arguments = spawnArgs))))
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_stranger", arguments = sayArgs("hi")))))

        store.finish()
        assertTrue(backend.sentPrompts.isEmpty())
        assertEquals(2, backend.replies.size)
        assertTrue(backend.replies.all { it.second.isError })
        assertEquals(3, store.state.members.size)
    }

    @Test
    fun spawnAgentBySupervisorReservesNameThenCreatesSessionAndStartsTask() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false

        val args = buildJsonObject {
            put("name", "Zaid")
            put("role", "QA Tester")
            put("instructions", "Test alarm scheduling and edge cases")
            put("first_task", "Check alarm edge cases")
        }
        val call = toolCall(GroupTool.spawn_agent, "ses_sup", arguments = args)
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(call)))

        assertTrue("zaid" in store.state.reservedNames)
        assertEquals(3, store.state.members.size)

        store.finish()

        assertFalse("zaid" in store.state.reservedNames)
        assertEquals(4, store.state.activeMembers.size)
        val zaid = store.state.memberByName("Zaid")
        assertNotNull(zaid)
        assertTrue(store.state.timeline.any { it is AgentGroupTimelineItem.MemberJoined && it.name == "Zaid" })
        val prompt = backend.sentPrompts.single { it.first == zaid!!.sessionID }
        assertTrue(prompt.second.contains("You are Zaid, the QA Tester"))
        assertTrue(prompt.second.contains("Check alarm edge cases"))
        assertTrue(backend.replies.any { it.first.id == call.id && !it.second.isError })
    }

    @Test
    fun spawnAgentRejectsDuplicateReservedNamesAndMemberCapExhaustively() = runTest {
        fun spawnArgs(name: String) = buildJsonObject {
            put("name", name)
            put("role", "QA")
            put("instructions", "Test")
        }

        val cappedBackend = FakeBackend()
        val cappedStore = store(baseState(group(maxMembers = 3)), cappedBackend, scope = this)
        cappedStore.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.spawn_agent, "ses_sup", 1, spawnArgs("NewName"))),
            ),
        )
        cappedStore.finish()
        assertEquals(1, cappedBackend.replies.size)
        assertTrue(cappedBackend.replies.single().second.isError)

        val backend = FakeBackend()
        val duplicateStore = store(baseState(), backend, scope = this)
        duplicateStore.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.spawn_agent, "ses_sup", 2, spawnArgs("ali"))),
            ),
        )
        val reserved = baseState().copy(reservedNames = setOf("hamza"))
        val reservedStore = store(reserved, backend, scope = this)
        reservedStore.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.spawn_agent, "ses_sup", 3, spawnArgs("Hamza"))),
            ),
        )
        duplicateStore.finish()
        reservedStore.finish()
        assertEquals(2, backend.replies.size)
        assertTrue(backend.replies.all { it.second.isError })
    }

    @Test
    fun busyMemberIsNotInterruptedByAgentChatterUntilRunEnds() = runTest {
        val backend = FakeBackend()
        val initial = baseState().copy(
            members = listOf(
                supervisor(),
                ali(),
                sana().copy(status = AgentGroupMemberStatus.Working),
            ),
            activeTurns = mapOf("m_sana" to AgentGroupFeature.ActiveMemberTurn("msg_prev", spokeViaTool = true)),
        )
        val store = store(initial, backend, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_ali", arguments = sayArgs("Ye screen abhi check karo", listOf("Sana")))),
            ),
        )
        store.finish()
        assertTrue(backend.sentPrompts.isEmpty())
        assertTrue(store.state.inboxes["m_sana"].orEmpty().isNotEmpty())

        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_sana")))
        store.finish()

        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sana", backend.sentPrompts.single().first)
        assertTrue(backend.sentPrompts.single().second.contains("Ye screen abhi check karo"))
    }

    @Test
    fun userMessageGoesToSupervisorAndSteersBusySupervisor() = runTest {
        val backend = FakeBackend()
        val initial = baseState().copy(
            turnsUsed = 9,
            members = listOf(
                supervisor().copy(status = AgentGroupMemberStatus.Working),
                ali(),
                sana(),
            ),
            activeTurns = mapOf("m_sup" to AgentGroupFeature.ActiveMemberTurn("msg_old", spokeViaTool = false)),
        )
        val store = store(initial, backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.UserSentMessage("Button red karo"))
        store.finish()

        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sup", backend.sentPrompts.single().first)
        assertEquals(OpenCodeDelivery.Steer, backend.sentPrompts.single().third)
        assertTrue(backend.sentPrompts.single().second.contains("[USER]: Button red karo"))
        assertEquals(0, store.state.turnsUsed)
        assertTrue(store.state.timeline.filterIsInstance<AgentGroupTimelineItem.UserText>().isNotEmpty())
    }

    @Test
    fun userAtMentionRoutesDirectlyToThatMember() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.UserSentMessage("@Sana dark theme bana do"))
        store.finish()

        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sana", backend.sentPrompts.single().first)
    }

    @Test
    fun requestAgentInApproveModeWaitsForUserThenApprovalSpawnsMember() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false

        val args = buildJsonObject {
            put("role", "QA Tester")
            put("reason", "Alarm notifications test karne hain")
            put("name", "Zaid")
        }
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.request_agent, "ses_ali", arguments = args))))
        store.finish()

        val card = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>().single()
        assertEquals(AgentRequestStatus.PendingUser, card.status)
        assertTrue(backend.sentPrompts.isEmpty())

        store.send(AgentGroupFeature.Action.ApproveAgentRequest(card.requestID))
        store.finish()

        val updatedCard = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>().single()
        assertEquals(AgentRequestStatus.Approved, updatedCard.status)
        assertNotNull(updatedCard.resolvedMemberID)
        val zaid = store.state.memberByName("Zaid")
        assertNotNull(zaid)
        assertTrue(backend.sentPrompts.any { it.first == zaid!!.sessionID && it.second.contains("Alarm notifications test karne hain") })
    }

    @Test
    fun requestAgentInFullAutoNotifiesSupervisorAndDeclinePathWorks() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(group(autonomy = AgentGroupAutonomy.FullAuto)), backend, scope = this)
        store.exhaustive = false

        val args = buildJsonObject {
            put("role", "Security Auditor")
            put("reason", "Permissions audit chahiye")
        }
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.request_agent, "ses_ali", arguments = args))))
        store.finish()

        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sup", backend.sentPrompts.single().first)
        assertTrue(backend.sentPrompts.single().second.contains("Security Auditor"))
        val card = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>().single()
        assertEquals(AgentRequestStatus.PendingSupervisor, card.status)

        store.send(AgentGroupFeature.Action.DeclineAgentRequest(card.requestID))
        store.finish()

        val declined = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>().single()
        assertEquals(AgentRequestStatus.Declined, declined.status)
    }

    @Test
    fun duplicateAgentRequestDoesNotCreateSecondCardOrSpamSupervisor() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(group(autonomy = AgentGroupAutonomy.FullAuto)), backend, scope = this)
        store.exhaustive = false

        val args = buildJsonObject {
            put("role", "QA Tester")
            put("reason", "Need tests")
        }
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.request_agent, "ses_ali", 1, args))))
        store.finish()
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.request_agent, "ses_sana", 2, args))))
        store.finish()

        assertEquals(1, store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentRequestItem>().size)
        assertEquals(1, backend.sentPrompts.size)
    }

    @Test
    fun fallbackPostsAssistantReplyOnlyWhenGroupSayWasNotUsedAndHonoursMentions() = runTest {
        val backend = FakeBackend()
        backend.fallbackReplies["ses_ali"] = "Files bana di hain. @Sana design check kar lo"
        val initial = baseState().copy(
            members = listOf(supervisor(), ali().copy(status = AgentGroupMemberStatus.Working), sana()),
            activeTurns = mapOf("m_ali" to AgentGroupFeature.ActiveMemberTurn("msg_anchor", spokeViaTool = false)),
        )
        val store = store(initial, backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_ali")))
        store.finish()

        val fallbackBubble = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentText>().single()
        assertTrue(fallbackBubble.isFallback)
        assertEquals("m_ali", fallbackBubble.memberID)
        assertTrue(backend.sentPrompts.any { it.first == "ses_sana" && it.second.contains("Files bana di hain") })

        val backend2 = FakeBackend()
        backend2.fallbackReplies["ses_ali"] = "Should not be posted"
        val initial2 = baseState().copy(
            members = listOf(supervisor(), ali().copy(status = AgentGroupMemberStatus.Working), sana()),
            activeTurns = mapOf("m_ali" to AgentGroupFeature.ActiveMemberTurn("msg_anchor", spokeViaTool = true)),
        )
        val store2 = store(initial2, backend2, scope = this)
        store2.exhaustive = false
        store2.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_ali")))
        store2.finish()

        assertTrue(store2.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentText>().isEmpty())
        assertEquals(AgentGroupMemberStatus.Idle, store2.state.members.first { it.id == "m_ali" }.status)
    }

    @Test
    fun budgetPauseStopsAutonomousLoopsUntilUserContinues() = runTest {
        val backend = FakeBackend()
        val clock = ImmediateClock()
        val store = store(baseState(group(maxTurns = 1)), backend, clock, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_ali", 1, sayArgs("Pehla kaam @Sana", listOf("Sana")))),
            ),
        )
        store.finish()
        assertEquals(1, store.state.turnsUsed)
        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sana", backend.sentPrompts.single().first)

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_sana", 2, sayArgs("@Ali tum karo", listOf("Ali")))),
            ),
        )
        store.finish()

        assertTrue(store.state.budgetPaused)
        assertTrue(store.state.inboxes["m_ali"].orEmpty().isNotEmpty())
        assertTrue(backend.sentPrompts.none { it.first == "ses_ali" })
        assertTrue(store.state.timeline.any { it is AgentGroupTimelineItem.SystemNotice && it.kind == SystemNoticeKind.BudgetPause })

        store.send(AgentGroupFeature.Action.ContinueAfterBudgetTapped)
        store.finish()

        assertFalse(store.state.budgetPaused)
        assertTrue(backend.sentPrompts.any { it.first == "ses_ali" })
    }

    @Test
    fun pauseAndInterruptAllControlDeliveriesAndRunningSessions() = runTest {
        val backend = FakeBackend()
        val initial = baseState().copy(
            members = listOf(supervisor(), ali().copy(status = AgentGroupMemberStatus.Working), sana()),
            activeTurns = mapOf("m_ali" to AgentGroupFeature.ActiveMemberTurn("msg_1")),
        )
        val store = store(initial, backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.PauseToggled)
        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_sup", 1, sayArgs("@Sana kaam karo", listOf("Sana")))),
            ),
        )
        store.finish()
        assertTrue(store.state.group.isPaused)
        assertTrue(backend.sentPrompts.isEmpty())

        store.send(AgentGroupFeature.Action.InterruptAllTapped)
        store.finish()
        assertEquals(listOf("ses_ali"), backend.interrupted)
        assertTrue(store.state.inboxes.isEmpty())
        assertEquals(AgentGroupMemberStatus.Idle, store.state.members.first { it.id == "m_ali" }.status)
    }

    @Test
    fun concurrencyLimitCapsParallelRunsUntilOneFinishes() = runTest {
        val backend = FakeBackend()
        backend.fallbackReplies["ses_ali"] = "NO_REPLY"
        val store = store(baseState(group(maxConcurrent = 1)), backend, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_sup", arguments = sayArgs("Team kaam shuru karo", listOf("all")))),
            ),
        )
        store.finish()

        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_ali", backend.sentPrompts.single().first)
        assertTrue(store.state.inboxes["m_sana"].orEmpty().isNotEmpty())

        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_ali")))
        store.finish()

        assertEquals(2, backend.sentPrompts.size)
        assertEquals("ses_sana", backend.sentPrompts.last().first)
    }

    @Test
    fun permissionRequestsAreScopedToGroupAndPermissionReplyRemovesOptimistically() = runTest {
        val backend = FakeBackend()
        val aliPermission = OpenCodePermissionRequest("perm_1", "ses_ali", "shell", listOf("ls"))
        val strangerPermission = OpenCodePermissionRequest("perm_2", "ses_outside", "edit", listOf("file.kt"))
        backend.pending = OpenCodePendingRequests(listOf(aliPermission, strangerPermission))
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.RequestsRefreshRequested)
        store.finish()

        assertEquals(listOf("perm_1"), store.state.pendingPermissions.map { it.id })
        assertEquals(AgentGroupMemberStatus.WaitingApproval, store.state.members.first { it.id == "m_ali" }.status)

        store.send(
            AgentGroupFeature.Action.PermissionReplied("ses_ali", "perm_1", OpenCodePermissionReply.Once),
        )
        assertTrue(store.state.pendingPermissions.isEmpty())
        store.finish()
    }

    @Test
    fun promptDeliveryFailureRequeuesEnvelopesAndRetriesAfterBackoff() = runTest {
        val backend = FakeBackend()
        backend.failNextSends = 1
        val clock = TestClock()
        val store = store(baseState(), backend, clock, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.UserSentMessage("Shuru karo"))
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "failed PromptDeliveryFinished")

        assertTrue(backend.sentPrompts.isEmpty())
        assertTrue(store.state.inboxes["m_sup"].orEmpty().isNotEmpty())

        clock.advance(2.seconds)
        store.receive(AgentGroupFeature.Action.DeliveryRetryElapsed("m_sup"))
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "retried PromptDeliveryFinished")
        store.finish()

        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sup", backend.sentPrompts.single().first)
        assertTrue(store.state.inboxes["m_sup"].isNullOrEmpty())
    }
}
