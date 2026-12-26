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
import ai.opencode.server.group.GroupEnvelope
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
        var throwAssistantReply: String? = null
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
            sendPrompt = { _, sessionID, text, delivery, attachments ->
                if (failNextSends > 0) {
                    failNextSends -= 1
                    throw IllegalStateException("simulated send failure")
                }
                sentPrompts += Triple(sessionID, if (attachments.isEmpty()) text else text + " [imgs:" + attachments.size + "]", delivery)
                messageCounter += 1
                "msg_$messageCounter"
            },
            interrupt = { _, sessionID -> interrupted += sessionID; true },
            assistantReply = { _, sessionID, _ ->
                val err = throwAssistantReply
                if (err != null) throw ai.opencode.server.OpenCodeClientError(err)
                fallbackReplies[sessionID]
            },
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
        maxConcurrent: Int = AgentGroup.DEFAULT_MAX_CONCURRENT_RUNS,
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
            connect = {
                kotlinx.coroutines.flow.flowOf(GroupToolsEvent.Attached(UUID.fromString("00000000-0000-0000-0000-000000000042")))
            },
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
        val clock = TestClock()
        val store = store(baseState(), backend, clock, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_ali", arguments = sayArgs("Layout ready @Sana dekh lo", listOf("Sana")))),
            ),
        )
        assertTrue(store.state.isPacing)
        assertTrue(backend.sentPrompts.isEmpty())

        clock.advance(AgentGroupFeature.AGENT_PACING_DELAY)
        store.receive(AgentGroupFeature.Action.PacingElapsed)
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "paced delivery")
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
    fun groupSayWakesOnlyOneNextSpeakerEvenWhenSentToAll() = runTest {
        val backend = FakeBackend()
        val clock = TestClock()
        val store = store(baseState(), backend, clock, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_sup", arguments = sayArgs("Team kaam shuru karo", listOf("all")))),
            ),
        )
        val bubble = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.AgentText>().single()
        assertEquals(1, bubble.toMemberIDs.size)
        assertEquals("m_ali", bubble.toMemberIDs.single())
        assertTrue(store.state.inboxes["m_sana"].isNullOrEmpty())
        assertTrue(backend.sentPrompts.isEmpty())

        clock.advance(AgentGroupFeature.AGENT_PACING_DELAY)
        store.receive(AgentGroupFeature.Action.PacingElapsed)
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "single responder")
        store.finish()

        assertEquals(listOf("ses_ali"), backend.sentPrompts.map { it.first })
    }

    @Test
    fun defaultGroupSettingsUseOneSpeakerAtATimeAndFullAuto() {
        val defaultGroup = AgentGroup(
            id = "grp_default",
            serverPersistenceID = server.persistenceID,
            title = "Default",
            directory = "/w",
            originalRequest = "Pakistani friends group chat",
            createdAt = baseTime,
            updatedAt = baseTime,
        )
        assertEquals(1, defaultGroup.maxConcurrentRuns)
        assertEquals(AgentGroupAutonomy.FullAuto, defaultGroup.autonomy)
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
        assertTrue(prompt.second.contains("You are Zaid"))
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
    fun busyMemberGetsThrottledGroupMessagesAfterWindowInsteadOfWaitingForRunEnd() = runTest {
        val backend = FakeBackend()
        val clock = TestClock()
        val initial = baseState().copy(
            members = listOf(
                supervisor(),
                ali(),
                sana().copy(status = AgentGroupMemberStatus.Working),
            ),
            activeTurns = mapOf("m_sana" to AgentGroupFeature.ActiveMemberTurn("msg_prev", spokeViaTool = true)),
            lastDeliveredAt = mapOf("m_sana" to kotlin.time.Duration.ZERO),
        )
        val store = store(initial, backend, clock, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.say, "ses_ali", arguments = sayArgs("Ye screen abhi check karo", listOf("Sana")))),
            ),
        )
        assertTrue(backend.sentPrompts.isEmpty())
        assertTrue(store.state.inboxes["m_sana"].orEmpty().isNotEmpty())

        clock.advance(AgentGroupFeature.AGENT_PACING_DELAY)
        store.receive(AgentGroupFeature.Action.PacingElapsed)
        clock.advance(15.seconds - AgentGroupFeature.AGENT_PACING_DELAY)
        store.receive(AgentGroupFeature.Action.BusySteerTimerElapsed("m_sana"))
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "busy steer delivery")
        store.finish()

        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_sana", backend.sentPrompts.single().first)
        assertEquals(OpenCodeDelivery.Steer, backend.sentPrompts.single().third)
        assertTrue(backend.sentPrompts.single().second.contains("Ye screen abhi check karo"))
    }

    @Test
    fun spawnTeamCreatesWholeTeamInParallelAndStartsIntrosForEveryone() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(group(maxConcurrent = 3)), backend, scope = this)
        store.exhaustive = false

        val args = buildJsonObject {
            put("members", buildJsonArray {
                for ((name, role) in listOf("Maya" to "UI Designer", "Leo" to "JS Developer", "Nina" to "QA Tester")) {
                    add(
                        buildJsonObject {
                            put("name", name)
                            put("role", role)
                            put("instructions", "Handle $role with clean work")
                            put("first_task", "Build the $role part")
                        },
                    )
                }
            })
        }
        val call = toolCall(GroupTool.spawn_team, "ses_sup", arguments = args)
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(call)))

        assertTrue(setOf("maya", "leo", "nina").all { it in store.state.reservedNames })

        store.finish()

        assertTrue(store.state.reservedNames.isEmpty())
        assertEquals(6, store.state.activeMembers.size)
        for (name in listOf("Maya", "Leo", "Nina")) {
            assertNotNull(store.state.memberByName(name))
        }
        assertEquals(3, store.state.timeline.filterIsInstance<AgentGroupTimelineItem.MemberJoined>().count { !it.bySupervisor || it.name in listOf("Maya", "Leo", "Nina") })
        assertEquals(3, backend.sentPrompts.size)
        for (triple in backend.sentPrompts) {
            assertTrue(triple.second.contains("in character", ignoreCase = true))
        }
        assertTrue(backend.replies.any { it.first.id == call.id && !it.second.isError })
    }

    @Test
    fun wordDeleteKeyHelpersRemoveWholeWordsAndSanitizeInput() {
        val value = androidx.compose.ui.text.input.TextFieldValue(
            text = "ringtone\uFFFD word two",
            selection = androidx.compose.ui.text.TextRange(11),
        )
        val clean = sanitizeIncomingTextField(value)
        assertEquals("ringtone word two", clean.text)
        assertFalse(clean.text.contains("\uFFFD"))

        val atEnd = androidx.compose.ui.text.input.TextFieldValue(
            text = "hello  brave world",
            selection = androidx.compose.ui.text.TextRange(18),
        )
        val afterOne = deletePreviousWord(atEnd)
        assertEquals("hello  brave ", afterOne.text)
        val afterTwo = deletePreviousWord(afterOne)
        assertEquals("hello  ", afterTwo.text)

        val forward = deleteNextWord(
            androidx.compose.ui.text.input.TextFieldValue("one two three", selection = androidx.compose.ui.text.TextRange(0)),
        )
        assertEquals(" two three", forward.text)
    }

    @Test
    fun sendImageToolPostsScreenshotBubbleWithoutDuplicateFallback() = runTest {
        val backend = FakeBackend()
        val store = TestStore(baseState(), AgentGroupFeature(), this) {
            this[ai.opencode.core.dependencies.DateClient] = DateClient { baseTime }
            this[UuidClient] = UuidClient.incrementing()
            this[Clock] = ImmediateClock()
            this[GroupToolsClient] = GroupToolsClient(
                connect = { backend.socketFlow },
                reply = { call, result -> backend.replies += (call to result); true },
            )
            this[ai.opencode.server.group.AgentGroupRuntimeClient] = backend.runtime()
            this[ai.opencode.server.group.AgentGroupStoreClient] = AgentGroupStoreClient(
                save = {}, load = { null }, list = { emptyList() }, remove = {},
            )
            this[ai.opencode.server.group.AgentGroupImageClient] = ai.opencode.server.group.AgentGroupImageClient(
                captureWebsite = { target, _, _ -> "/tmp/${target.hashCode().toUInt()}.jpg" },
                importImageFile = { path, _ -> path },
                importImageUri = { uri, _ -> uri },
            )
        }
        store.exhaustive = false

        val args = buildJsonObject {
            put("website_url", "index.html")
            put("caption", "Ye lo screenshot!")
        }
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.send_image, "ses_sup", arguments = args))))
        store.finish()

        val image = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.ImagePost>().single()
        assertEquals("m_sup", image.memberID)
        assertEquals("Ye lo screenshot!", image.caption)
        assertTrue(backend.replies.any { !it.second.isError })
    }

    @Test
    fun providerErrorNoticeIsShownAndGroupAutoPauses() = runTest {
        val backend = FakeBackend()
        backend.throwAssistantReply = "Free usage limit reached. Connect a provider or switch models."
        val initial = baseState().copy(
            members = listOf(supervisor().copy(status = AgentGroupMemberStatus.Working), ali(), sana()),
            activeTurns = mapOf("m_sup" to AgentGroupFeature.ActiveMemberTurn("msg_prev", spokeViaTool = false)),
        )
        val store = store(initial, backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_sup")))
        store.finish()

        assertTrue(store.state.budgetPaused)
        val notice = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.SystemNotice>()
            .firstOrNull { it.kind == SystemNoticeKind.ProviderError }
        assertNotNull(notice)
        assertEquals("Supervisor", notice!!.args.firstOrNull())
        assertTrue(notice.args.getOrNull(1).orEmpty().contains("Free usage limit"))
        assertTrue(backend.sentPrompts.isEmpty())
    }

    @Test
    fun promptsWaitUntilGroupMcpSocketIsAttached() = runTest {
        val envelope = GroupEnvelope("e1", "User", "Start building", isUser = true, priority = true, createdAt = baseTime)
        val waiting = baseState().copy(
            socketStatus = AgentGroupFeature.SocketStatus.Connecting,
            inboxes = mapOf("m_sup" to listOf(envelope)),
        )
        val feature = AgentGroupFeature()
        val blocked = feature.scheduleDeliveries(waiting)
        assertEquals(waiting, blocked.state)
        assertEquals(ai.opencode.core.store.Effect.none(), blocked.effect)

        val attached = waiting.copy(socketStatus = AgentGroupFeature.SocketStatus.Attached)
        val testStore = TestStore(attached, feature, this) {
            this[ai.opencode.core.dependencies.DateClient] = DateClient { baseTime }
            this[UuidClient] = UuidClient.incrementing()
            this[Clock] = ImmediateClock()
            this[ai.opencode.server.group.AgentGroupRuntimeClient] = FakeBackend().runtime()
            this[GroupToolsClient] = GroupToolsClient(connect = { kotlinx.coroutines.flow.emptyFlow() }, reply = { _, _ -> false })
            this[ai.opencode.server.group.AgentGroupStoreClient] = AgentGroupStoreClient(save = {}, load = { null }, list = { emptyList() }, remove = {})
        }
        val ready = testStore.withDependencies { feature.scheduleDeliveries(attached) }
        assertEquals(emptyMap<String, List<GroupEnvelope>>(), ready.state.inboxes)
        assertTrue(ready.state.inFlightDeliveries.contains("m_sup"))
        testStore.finish()
    }

    @Test
    fun userMessageStripsReplacementCharacters() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.UserSentMessage("ringtone\uFFFD\uFFFD\uFFFD"))
        store.finish()

        val userText = store.state.timeline.filterIsInstance<AgentGroupTimelineItem.UserText>().single()
        assertEquals("ringtone", userText.text)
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
        // One speaker at a time: the requester is told first; the new member's task follows after that turn.
        assertEquals(listOf("ses_ali"), backend.sentPrompts.map { it.first })

        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_ali")))
        store.receive({ it is AgentGroupFeature.Action.TurnFallbackResolved }, "ali turn settled")
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "zaid first task")
        store.finish()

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
        // Sana is still the active speaker until her run ends; one-at-a-time turns hand over then.
        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_sana")))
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
        val envAli = GroupEnvelope("e_ali", "Supervisor", "Ali kaam karo", createdAt = baseTime)
        val envSana = GroupEnvelope("e_sana", "Supervisor", "Sana kaam karo", createdAt = baseTime.plusMillis(1))
        val initial = baseState(group(maxConcurrent = 1)).copy(
            inboxes = mapOf("m_ali" to listOf(envAli), "m_sana" to listOf(envSana)),
            isPacing = true,
        )
        val store = store(initial, backend, scope = this)
        store.exhaustive = false

        store.send(AgentGroupFeature.Action.PacingElapsed)
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "first delivery")
        assertEquals(1, backend.sentPrompts.size)
        assertEquals("ses_ali", backend.sentPrompts.single().first)
        assertTrue(store.state.inboxes["m_sana"].orEmpty().isNotEmpty())

        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_ali")))
        store.receive({ it is AgentGroupFeature.Action.TurnFallbackResolved }, "ali turn settled")
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "second delivery")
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

    private fun dmArgs(to: String, message: String) = buildJsonObject {
        put("to", to)
        put("message", message)
    }

    @Test
    fun dmToolDeliversPrivateMessageOnlyToRecipientAndNeverPostsToGroup() = runTest {
        val backend = FakeBackend()
        val clock = TestClock()
        val store = store(baseState(), backend, clock, scope = this)
        store.exhaustive = false

        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.dm, "ses_ali", arguments = dmArgs("Sana", "Sirf tumhare liye baat hai"))),
            ),
        )
        val key = ai.opencode.server.group.dmThreadKey("m_ali", "m_sana")
        val message = store.state.dmThreads[key]?.single()
        assertNotNull(message)
        assertEquals("m_ali", message!!.fromMemberID)
        assertEquals("Sirf tumhare liye baat hai", message.text)
        assertTrue(store.state.timeline.none { it is AgentGroupTimelineItem.AgentText || it is AgentGroupTimelineItem.UserText })
        assertTrue(store.state.isPacing)
        assertEquals(1, store.state.inboxes["m_sana"].orEmpty().count { it.isDm })
        assertTrue(store.state.inboxes["m_sup"].isNullOrEmpty())
        assertTrue(backend.sentPrompts.isEmpty())

        clock.advance(AgentGroupFeature.AGENT_PACING_DELAY)
        store.receive(AgentGroupFeature.Action.PacingElapsed)
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "private dm delivery")
        store.finish()

        assertEquals(listOf("ses_sana"), backend.sentPrompts.map { it.first })
        val prompt = backend.sentPrompts.single().second
        assertTrue(prompt.contains("[PRIVATE DM from Ali"))
        assertTrue(prompt.contains("Sirf tumhare liye baat hai"))
        assertTrue(prompt.contains("group_dm"))
        assertTrue(backend.replies.any { !it.second.isError })
    }

    @Test
    fun dmToUnknownMemberIsRefused() = runTest {
        val backend = FakeBackend()
        val store = store(baseState(), backend, scope = this)
        store.exhaustive = false
        store.send(AgentGroupFeature.Action.SocketEvent(GroupToolsEvent.Call(toolCall(GroupTool.dm, "ses_ali", arguments = dmArgs("Nobody", "hi")))))
        store.finish()
        assertTrue(backend.replies.single().second.isError)
        assertTrue(backend.sentPrompts.isEmpty())
        assertTrue(store.state.dmThreads.isEmpty())
    }

    @Test
    fun userGhostwrittenDmGoesOutAsThatMemberAndRepliesStayPrivateWithThreadHistory() = runTest {
        val backend = FakeBackend()
        val clock = TestClock()
        val store = store(baseState(), backend, clock, scope = this)
        store.exhaustive = false
        val key = ai.opencode.server.group.dmThreadKey("m_ali", "m_sana")

        // The user writes from Ali's DM screen: it goes out as Ali.
        store.send(AgentGroupFeature.Action.UserDmSent(asMemberID = "m_ali", toMemberID = "m_sana", text = "Mujhe tumse kuch baat karni hai"))
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "ghostwritten dm delivered")
        store.finish()

        assertEquals(listOf("ses_sana"), backend.sentPrompts.map { it.first })
        assertTrue(backend.sentPrompts.single().second.contains("[PRIVATE DM from Ali"))
        assertEquals("m_ali", store.state.dmThreads[key]?.single()?.fromMemberID)
        assertTrue(store.state.timeline.none { it is AgentGroupTimelineItem.AgentText || it is AgentGroupTimelineItem.UserText })

        // Sana answers privately via group_dm — not in the group.
        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.dm, "ses_sana", 2, dmArgs("Ali", "Haan bolo kya baat hai?"))),
            ),
        )
        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_sana")))
        clock.advance(AgentGroupFeature.AGENT_PACING_DELAY)
        store.receive(AgentGroupFeature.Action.PacingElapsed)
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "sana private reply to ali")
        store.finish()

        assertEquals(2, backend.sentPrompts.size)
        val toAli = backend.sentPrompts.last()
        assertEquals("ses_ali", toAli.first)
        assertTrue(toAli.second.contains("[PRIVATE DM from Sana"))
        assertTrue(toAli.second.contains("Haan bolo kya baat hai?"))
        // Ali sees the earlier message as his own, so he never denies sending it.
        assertTrue(toAli.second.contains("You (Ali): Mujhe tumse kuch baat karni hai"))
        assertTrue(store.state.timeline.none { it is AgentGroupTimelineItem.AgentText })
        assertEquals(2, store.state.dmThreads[key]?.size)
    }

    @Test
    fun ghostwrittenDmResumesAfterBudgetPauseAndRepliesStayPrivate() = runTest {
        val backend = FakeBackend()
        val clock = TestClock()
        val initial = baseState(group(maxTurns = 3)).copy(budgetPaused = true, turnsUsed = 3)
        val store = store(initial, backend, clock, scope = this)
        store.exhaustive = false
        val key = ai.opencode.server.group.dmThreadKey("m_ali", "m_sana")
        assertTrue(store.state.budgetPaused)

        // Writing from Sana's DM is an explicit user nudge: the limit resets and Ali is woken privately.
        store.send(AgentGroupFeature.Action.UserDmSent(asMemberID = "m_sana", toMemberID = "m_ali", text = "Ali tumse ek baat karni thi"))
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "ali gets ghostwritten dm")
        store.finish()

        assertFalse(store.state.budgetPaused)
        assertEquals(0, store.state.turnsUsed)
        assertEquals(listOf("ses_ali"), backend.sentPrompts.map { it.first })
        assertTrue(backend.sentPrompts.single().second.contains("[PRIVATE DM from Sana"))
        assertTrue(store.state.timeline.none { it is AgentGroupTimelineItem.AgentText || it is AgentGroupTimelineItem.UserText })

        // Ali answers privately; the private chat keeps going without the user typing again.
        store.send(
            AgentGroupFeature.Action.SocketEvent(
                GroupToolsEvent.Call(toolCall(GroupTool.dm, "ses_ali", 2, dmArgs("Sana", "Haan bolo, kya baat hai?"))),
            ),
        )
        store.send(AgentGroupFeature.Action.ServerStreamEvent(OpenCodeServerEvent.ExecutionEnded("ses_ali")))
        clock.advance(AgentGroupFeature.AGENT_PACING_DELAY)
        store.receive(AgentGroupFeature.Action.PacingElapsed)
        store.receive({ it is AgentGroupFeature.Action.PromptDeliveryFinished }, "sana gets ali private reply")
        store.finish()

        assertEquals(listOf("ses_ali", "ses_sana"), backend.sentPrompts.map { it.first })
        val toSana = backend.sentPrompts.last().second
        assertTrue(toSana.contains("[PRIVATE DM from Ali"))
        assertTrue(toSana.contains("Haan bolo, kya baat hai?"))
        assertTrue(toSana.contains("OWN YOUR WORDS"))
        assertFalse(store.state.budgetPaused)
        assertEquals(listOf("m_sana", "m_ali"), store.state.dmThreads[key].orEmpty().map { it.fromMemberID })
        assertTrue(backend.savedSnapshots.any { it.dmThreads[key]?.size == 2 })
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
