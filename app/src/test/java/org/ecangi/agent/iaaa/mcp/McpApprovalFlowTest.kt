package org.ecangi.agent.iaaa.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.council.CouncilMember
import org.ecangi.agent.iaaa.council.CouncilModule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections

/** The real path the model takes: orchestrator -> approval card -> tool. Direct tool calls would skip exactly what
 * broke before. */
class McpApprovalFlowTest {
    private class Script(private val calls: List<NativeToolCall>) : LLMProvider {
        private var round = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (round++ == 0) ModelTurn(null, calls) else ModelTurn("done")
    }

    private val store = McpStore(File(File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() },
        "mcp_servers.json"))
    private val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write")))
    private val module = McpModule(McpHub(store, { McpClient(it.id, it.url, McpTransport(fake.client())) }), store)

    private fun drive(approval: SessionToolApproval, tools: List<org.ecangi.agent.iaaa.NativeTool>,
                      permissions: Map<String, org.ecangi.agent.iaaa.ToolPermission>, call: NativeToolCall,
                      owner: Boolean) = runBlocking {
        val answer = async(Dispatchers.Default) {
            NativeToolOrchestrator(Script(listOf(call)), tools, permissions, approval,
                allowModules = false).run("do it")
        }
        val shown = withTimeout(10_000) { approval.pending.first { it != null } }!!
        approval.decide(shown.id, owner)
        shown to answer.await()
    }

    @Test fun addingAServerShowsTheOwnerTheExactAddressAndThenRuns() {
        val args = JSONObject().put("name", "Docs").put("url", "https://tools.example.com/mcp")
        val (shown, answer) = drive(SessionToolApproval(), module.tools, module.toolPermissions,
            NativeToolCall("1", "mcp_add_server", args.toString()), true)
        assertEquals("https://tools.example.com/mcp", shown.target)
        assertTrue(answer.toolResults.single().success); assertEquals(1, store.all().size)
    }

    @Test fun refusingStopsTheCallAndNothingIsSentToTheServer() {
        val args = JSONObject().put("name", "Docs").put("url", "https://tools.example.com/mcp")
        val (_, answer) = drive(SessionToolApproval(), module.tools, module.toolPermissions,
            NativeToolCall("1", "mcp_add_server", args.toString()), false)
        assertFalse(answer.toolResults.single().success); assertEquals(0, store.all().size);
            assertTrue(fake.methods.isEmpty())
    }

    @Test fun anActionShowsServerToolAndInputBeforeItRuns() {
        module.tools.first { it.definition.name == "mcp_add_server" }.let { t ->
            runBlocking { t.execute(JSONObject().put("name", "Docs").put("url", "https://tools.example.com/mcp")) } }
        val id = store.all().single().id; val contract = store.find(id)!!.tools.single().contractHash
        val args = JSONObject().put("server", id).put("tool", "write").put("contract", contract).put("arguments",
            JSONObject().put("text", "hello"))
        val (shown, answer) = drive(SessionToolApproval(), module.tools, module.toolPermissions,
            NativeToolCall("2", "mcp_act", args.toString()), true)
        assertTrue(shown.preview, listOf("Docs", "https://tools.example.com/mcp", "write", "hello")
            .all { it in shown.preview })
        // The fingerprint is compared by the program (McpHub refuses another one); it is no text for him.
        assertFalse(shown.preview, contract.take(16) in shown.preview)
        assertTrue(answer.toolResults.single().success); assertEquals(1, fake.methods.count { it == "tools/call" })
    }

    @Test fun theCouncilQuestionIsShownWholeBeforeAnyModelIsAsked() {
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val council = CouncilModule(listOf(CouncilMember.of("A") { asked += it; "x 1" },
            CouncilMember.of("B") { asked += it; "x 1" }))
        val (shown, answer) = drive(SessionToolApproval(), council.tools, council.toolPermissions,
            NativeToolCall("3", "council_ask", JSONObject().put("question", "what is one plus one?").toString()), true)
        assertTrue(shown.preview.contains("what is one plus one?")); assertEquals(2, asked.size)
        assertTrue(answer.toolResults.single().success)
    }

    @Test fun refusingTheCouncilSendsNothing() {
        val asked = mutableListOf<String>()
        val council = CouncilModule(listOf(CouncilMember.of("A") { asked += it; "x" }))
        val (_, answer) = drive(SessionToolApproval(), council.tools, council.toolPermissions,
            NativeToolCall("3", "council_ask", JSONObject().put("question", "private?").toString()), false)
        assertFalse(answer.toolResults.single().success); assertTrue(asked.isEmpty())
    }
}
