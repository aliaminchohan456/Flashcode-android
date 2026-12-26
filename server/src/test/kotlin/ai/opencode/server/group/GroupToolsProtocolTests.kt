package ai.opencode.server.group

import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.clienttools.ClientToolResult
import ai.opencode.server.clienttools.JsonRpcID
import ai.opencode.server.model.OpenCodeModelRef
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.util.UUID

class GroupToolsProtocolTests {
    @get:Rule val isolation = TestIsolationRule()

    private val server = OpenCodeServer(url = "https://studio.example.ts.net:4096", username = "opencode", password = "pw")
    private val connection = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    @Test
    fun handshakeEchoesVersionAndUsesGroupServerName() {
        val init = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}"""
        val step = GroupToolsProtocol.handle(init, connection) as GroupToolsProtocol.Step.Send
        val result = json.parseToJsonElement(step.text).jsonObject["result"]!!.jsonObject
        assertEquals("2025-06-18", result["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals("group", result["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)

        assertEquals(
            GroupToolsProtocol.Step.Attached,
            GroupToolsProtocol.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", connection),
        )
    }

    @Test
    fun toolsListExposesGroupSchemasAndRespectsOfferedSubset() {
        val list = GroupToolsProtocol.handle("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""", connection)
            as GroupToolsProtocol.Step.Send
        val tools = json.parseToJsonElement(list.text).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        val names = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("say", "dm", "request_agent", "spawn_agent", "spawn_team", "send_image", "finish", "members"), names)

        val say = tools[0].jsonObject
        assertTrue(say.containsKey("description"))
        val required = say["inputSchema"]!!.jsonObject["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("message"), required)

        val onlySay = GroupToolsProtocol.handle(
            """{"jsonrpc":"2.0","id":3,"method":"tools/list"}""",
            connection,
            offered = setOf(GroupTool.say),
        ) as GroupToolsProtocol.Step.Send
        val onlyTools = json.parseToJsonElement(onlySay.text).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(1, onlyTools.size)
    }

    @Test
    fun toolCallCarriesCallerSessionAndFullArgumentsIncludingToAndModel() {
        val payload = """
            {
              "jsonrpc":"2.0",
              "id":"call-7",
              "method":"tools/call",
              "params":{
                "name":"spawn_agent",
                "arguments":{
                  "name":"Ali",
                  "role":"Android Developer",
                  "instructions":"Build scheduler",
                  "to":["Sana"],
                  "model":{"id":"claude-sonnet-4-5","providerID":"anthropic","variant":"high"}
                },
                "_meta":{"ai.opencode/sessionID":"ses_sup_123"}
              }
            }
        """.trimIndent()
        val step = GroupToolsProtocol.handle(payload, connection) as GroupToolsProtocol.Step.Call
        val call = step.call
        assertEquals(GroupTool.spawn_agent, call.tool)
        assertEquals("ses_sup_123", call.sessionID)
        assertEquals("Ali", call.stringArg("name"))
        assertEquals(listOf("Sana"), call.stringListArg("to"))
        assertEquals(OpenCodeModelRef("claude-sonnet-4-5", "anthropic", "high"), call.modelArg("model"))
        assertEquals("Ali", call.arguments["name"]!!.jsonPrimitive.content)
        assertNull(call.modelArg("missing"))
    }

    @Test
    fun unknownOrUnofferedToolsAndMethodsAreRefused() {
        val badTool = GroupToolsProtocol.handle(
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"delete_everything","arguments":{}}}""",
            connection,
        ) as GroupToolsProtocol.Step.Send
        assertEquals(-32602, json.parseToJsonElement(badTool.text).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())

        val unoffered = GroupToolsProtocol.handle(
            """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"spawn_agent","arguments":{}}}""",
            connection,
            offered = setOf(GroupTool.say),
        ) as GroupToolsProtocol.Step.Send
        assertEquals(-32602, json.parseToJsonElement(unoffered.text).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())

        val badMethod = GroupToolsProtocol.handle("""{"jsonrpc":"2.0","id":6,"method":"resources/list"}""", connection)
            as GroupToolsProtocol.Step.Send
        assertEquals(-32601, json.parseToJsonElement(badMethod.text).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertNull(GroupToolsProtocol.handle("not json at all", connection))
    }

    @Test
    fun socketRequestTargetsGroupClientMcpEndpointAndAuthorizes() {
        val request = GroupToolsProtocol.request(GroupToolsTarget(server, "/work/alarm"))!!
        assertEquals("/api/experimental/client-mcp", request.url.encodedPath)
        assertEquals("group", request.url.queryParameter("name"))
        assertEquals("/work/alarm", request.url.queryParameter("location[directory]"))
        assertEquals(server.basicAuthorization, request.header("Authorization"))
    }

    @Test
    fun socketsAnswerEachCallExactlyOnceAndRefuseUnansweredOnClose() {
        val sockets = GroupToolsSockets()
        val sent = mutableListOf<String>()
        sockets.add(connection) { frame ->
            sent += frame
            true
        }
        val first = GroupToolCall(connection, JsonRpcID.Number(1), GroupTool.say)
        val second = GroupToolCall(connection, JsonRpcID.Number(2), GroupTool.say)
        sockets.received(first)
        sockets.received(second)

        assertTrue(sockets.reply(first, GroupToolsProtocol.textResult("ok")))
        assertFalse(sockets.reply(first, GroupToolsProtocol.textResult("again")))

        sockets.close(connection, "disconnected")
        assertEquals(2, sent.size)
        val lastReply = json.parseToJsonElement(sent.last()).jsonObject
        assertEquals(2, lastReply["id"]!!.jsonPrimitive.content.toInt())
        assertTrue(lastReply["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun snapshotCodecRoundTripsEveryTimelineKindAndInboxes() {
        val time = Instant.ofEpochMilli(1_700_000_000_000)
        val group = AgentGroup(
            id = "grp_1",
            serverPersistenceID = "srv",
            title = "Alarm App",
            directory = "/work/alarm",
            originalRequest = "Aik alarm app bna do",
            autonomy = AgentGroupAutonomy.ApproveNewAgents,
            defaultModel = OpenCodeModelRef("m1", "opencode", null),
            createdAt = time,
            updatedAt = time,
        )
        val member = AgentGroupMember(
            id = "m_ali",
            name = "Ali",
            role = "Android Developer",
            kind = AgentGroupMemberKind.Member,
            instructions = "Own alarm logic",
            sessionID = "ses_1",
            model = OpenCodeModelRef("m1", "opencode"),
            colorIndex = 3,
            status = AgentGroupMemberStatus.Working,
            currentTask = "Writing AlarmScheduler",
            hasReceivedBootstrap = true,
            joinedAt = time,
        )
        val snapshot = AgentGroupSnapshot(
            group = group,
            members = listOf(member),
            timeline = listOf(
                AgentGroupTimelineItem.UserText("t1", "Build it", listOf("Ali"), time),
                AgentGroupTimelineItem.AgentText("t2", "m_ali", "Shuru kar raha hoon", listOf("m_sana"), time, isFallback = true),
                AgentGroupTimelineItem.MemberJoined("t3", "m_ali", "Ali", "Android Developer", true, time),
                AgentGroupTimelineItem.AgentRequestItem(
                    "t4", "req_1", "m_ali", "QA Tester", "Need tests", "Zaid", AgentRequestStatus.PendingUser,
                    createdAt = time, updatedAt = time,
                ),
                AgentGroupTimelineItem.SystemNotice("t5", SystemNoticeKind.BudgetPause, listOf("40"), time),
            ),
            inboxes = mapOf("m_ali" to listOf(GroupEnvelope("e1", "User", "Hurry up", isUser = true, priority = true, createdAt = time))),
            turnsUsed = 4,
        )
        val encoded = AgentGroupCodec.encode(snapshot)
        val decoded = AgentGroupCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(snapshot, decoded)
        val withDm = snapshot.copy(
            dmThreads = mapOf(
                dmThreadKey("m_ali", "m_sana") to listOf(
                    AgentDirectMessage("d1", "m_ali", "Suno baat karni hai", time),
                    AgentDirectMessage("d2", "m_sana", "Bolo kya baat hai?", time),
                ),
            ),
        )
        assertEquals(withDm, AgentGroupCodec.decode(AgentGroupCodec.encode(withDm)))
        assertEquals(dmThreadKey("m_ali", "m_sana"), dmThreadKey("m_sana", "m_ali"))
    }

    @Test
    fun snapshotCodecReturnsNullForCorruptJson() {
        assertNull(AgentGroupCodec.decode("{broken json"))
        assertNull(AgentGroupCodec.decode("""{"unexpected":true}"""))
    }
}
