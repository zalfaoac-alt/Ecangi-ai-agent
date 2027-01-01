package org.ecangi.agent.iaaa

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.council.CouncilMember
import org.ecangi.agent.iaaa.council.CouncilModule
import org.ecangi.agent.iaaa.mcp.FakeMcpServer
import org.ecangi.agent.iaaa.mcp.McpClient
import org.ecangi.agent.iaaa.mcp.McpHub
import org.ecangi.agent.iaaa.mcp.McpModule
import org.ecangi.agent.iaaa.mcp.McpStore
import org.ecangi.agent.iaaa.mcp.McpTransport
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** COU-01, MCP-02, X-02: an approval card shown before a module was switched off and on again must not run later. */
class ApprovalAfterToggleTest {
    private class Script(private val call: NativeToolCall) : LLMProvider {
        private var round = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (round++ == 0) ModelTurn(null, listOf(call)) else ModelTurn("done")
    }

    private fun registry(): ModuleRegistry {
        val dir = java.nio.file.Files.createTempDirectory("toggle").toFile()
        return ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
    }

    @Test fun aCouncilApprovalFromBeforeTheModuleWasToggledSendsNothing() = runBlocking {
        val asked = mutableListOf<String>()
        val registry = registry()
        registry.register(CouncilModule(listOf(CouncilMember.of("A") { asked += it; "x" })))
        assertTrue(registry.setEnabled(CouncilModule.ID, true, confirmed = true))
        val approval = SessionToolApproval()
        val call = NativeToolCall("1", "council_ask", JSONObject().put("question", "what is two plus two?").toString())
        val answer = async(Dispatchers.Default) {
            NativeToolOrchestrator(Script(call), emptyList(), emptyMap(), approval,
                moduleRegistry = registry).run("ask")
        }
        val shown = withTimeout(10_000) { approval.pending.first { it != null } }!!
        registry.setEnabled(CouncilModule.ID, false); registry.setEnabled(CouncilModule.ID, true, confirmed = true)
        approval.decide(shown.id, true)
        val record = answer.await().toolResults.single()
        assertTrue("nothing was asked of any model", asked.isEmpty())
        assertEquals("MODULE_DISABLED", record.output)
    }

    @Test fun anMcpApprovalFromBeforeTheModuleWasToggledSendsNothing() = runBlocking {
        val registry = registry()
        val store = McpStore(File(java.nio.file.Files.createTempDirectory("mcp").toFile(), "s.json"))
        val module = McpModule(McpHub(store, { McpClient(it.id, it.url, McpTransport(FakeMcpServer().client())) }),
            store)
        registry.register(module)
        assertTrue(registry.setEnabled(McpModule.ID, true, confirmed = true))
        val approval = SessionToolApproval()
        val args = JSONObject().put("name", "Docs").put("url", "https://tools.example.com/mcp")
        val call = NativeToolCall("1", "mcp_add_server", args.toString())
        val answer = async(Dispatchers.Default) {
            NativeToolOrchestrator(Script(call), emptyList(), emptyMap(), approval,
                moduleRegistry = registry).run("add")
        }
        val shown = withTimeout(10_000) { approval.pending.first { it != null } }!!
        registry.setEnabled(McpModule.ID, false); registry.setEnabled(McpModule.ID, true, confirmed = true)
        approval.decide(shown.id, true)
        assertEquals("MODULE_DISABLED", answer.await().toolResults.single().output)
    }

    private class TwoCalls(private val calls: List<NativeToolCall>) : LLMProvider {
        private var round = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (round++ == 0) ModelTurn(null, calls) else ModelTurn("done")
    }

    /** Q-03: two council asks in one run each get their own card and send their own exact text once. */
    @Test fun twoCouncilAsksInOneRunEachNeedTheirOwnApprovalAndSendTheirOwnTextOnce() = runBlocking {
        val asked = mutableListOf<String>()
        val registry = registry()
        registry.register(CouncilModule(listOf(CouncilMember.of("A") { asked += it; "x" })))
        assertTrue(registry.setEnabled(CouncilModule.ID, true, confirmed = true))
        val approval = SessionToolApproval()
        val calls = listOf("what is two plus two?", "what is three plus three?").mapIndexed { i, q ->
            NativeToolCall("c$i", "council_ask", JSONObject().put("question", q).toString())
        }
        val answer = async(Dispatchers.Default + PhoneIntents.Owner("ask the council twice")) {
            NativeToolOrchestrator(TwoCalls(calls), emptyList(), emptyMap(), approval,
                moduleRegistry = registry).run("ask")
        }
        val seen = mutableSetOf<String>()
        repeat(2) {
            val card = withTimeout(10_000) { approval.pending.first { it != null && it.id !in seen } }!!
            seen += card.id
            approval.decide(card.id, true)
        }
        val records = answer.await().toolResults
        assertEquals(2, seen.size)
        assertEquals(2, records.size)
        val why = records.joinToString { it.output.take(120) }
        assertEquals(why, setOf("what is two plus two?", "what is three plus three?"), asked.toSet())
        assertEquals("each text was sent exactly once", 2, asked.size)
    }
}
