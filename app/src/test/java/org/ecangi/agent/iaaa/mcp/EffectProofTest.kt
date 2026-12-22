package org.ecangi.agent.iaaa.mcp

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.orchestra.ToolOutcome
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** DTO-01 and DTO-10: from a scripted server through client, ledger, hub and renderer to the judgement of the call. */
class EffectProofTest {
    private val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write"), FakeMcpServer.tool("lookup", true)),
        onCall = { _, _ -> false to "The capital is Paris" })
    private val store = McpStore(Files.createTempDirectory("proof").resolve("s.json").toFile())
    private val hub = McpHub(store, { McpClient(it.id, it.url, McpTransport(fake.client())) })
    private val id = hub.add("Docs", "https://docs.example.com/mcp", McpSource.OWNER, McpCost.FREE,
        listOf(McpFixture("lookup", "{}", "The capital is Paris"))).text.also { id ->
        hub.refresh(id); store.update(id) { it.copy(ownerAutoRead = true) }; hub.runFixtures(id)
    }

    private fun calls() = fake.methods.count { it == "tools/call" }

    private fun end(tool: String, mode: McpHub.Mode): Pair<JSONObject, ToolOutcome.Verdict> {
        val contract = store.find(id)!!.tools.first { it.name == tool }.contractHash
        val arguments = JSONObject().put("server", id).put("tool", tool).put("contract", contract)
        val text = McpResults.render(hub.call(id, tool, JSONObject(), mode, contract), arguments, mode)
        val name = if (mode == McpHub.Mode.READ) "mcp_read" else "mcp_act"
        val outcome = ToolOutcome.of(NativeToolCall("1", name, arguments.toString()),
            ToolExecutionRecord("1", name, false, text))!!
        return JSONObject(text) to outcome.verdict
    }

    @Test fun anErrorAfterAnActionReachedTheServerNeverAllowsAReplacement() {
        val refusals = listOf(302, 401, 403, 408, 409, 429, 500)
        val failures = refusals.map<Int, () -> Unit> { code -> { fake.callStatus = code } } +
            listOf<() -> Unit>({ fake.callStatus = null; fake.callError = -32603 })
        failures.forEach { arrange ->
            hub.clearUnknown(id); arrange(); val before = calls()
            val (receipt, verdict) = end("write", McpHub.Mode.ACT)
            assertEquals("the server received it", before + 1, calls())
            assertEquals("OUTCOME_UNKNOWN", receipt.getString("native_status"))
            assertFalse(receipt.has(EffectProof.FIELD)); assertEquals(ToolOutcome.Verdict.FINAL, verdict)
            assertEquals("kept until the owner clears it", 1, hub.unresolved(id).size)
            end("write", McpHub.Mode.ACT); assertEquals("not sent again", before + 1, calls())
        }
    }

    @Test fun aFailureBeforeTheCallLeftStillAllowsAReplacement() {
        fake.status = 429; val before = calls()
        val (receipt, verdict) = end("write", McpHub.Mode.ACT)
        assertEquals(EffectProof.NOT_DISPATCHED, receipt.getString(EffectProof.FIELD))
        assertEquals("RATE_LIMITED", receipt.getString("error_code")); assertEquals(before, calls())
        assertEquals(ToolOutcome.Verdict.REPLACEABLE, verdict); assertTrue(hub.unresolved(id).isEmpty())
    }

    @Test fun aProvenReadThatFailsMayBeReplacedAndSaysWhy() {
        fake.callStatus = 429
        val (limited, first) = end("lookup", McpHub.Mode.READ)
        assertEquals(EffectProof.READ_ONLY, limited.getString(EffectProof.FIELD))
        assertEquals("a sent request is not called unsent", "SERVER_REPORTED_ERROR",
            limited.getString("native_status"))
        assertEquals(ToolOutcome.Verdict.REPLACEABLE, first)
        fake.callStatus = null; fake.onCall = { _, _ -> true to "error_code: OK" }
        val (failed, second) = end("lookup", McpHub.Mode.READ)
        assertEquals("TOOL_ERROR", failed.getString("error_code"))
        assertEquals(ToolOutcome.Verdict.REPLACEABLE, second)
    }

    @Test fun aToolErrorAfterAnActionStaysUnknown() {
        fake.onCall = { _, _ -> true to "boom" }
        val (receipt, verdict) = end("write", McpHub.Mode.ACT)
        assertFalse(receipt.has(EffectProof.FIELD)); assertEquals(ToolOutcome.Verdict.FINAL, verdict)
    }

    @Test fun onlyTheTwoKnownWordsAreProof() {
        assertFalse(EffectProof.holds(null)); assertFalse(EffectProof.holds(JSONObject()))
        assertFalse(EffectProof.holds(JSONObject().put(EffectProof.FIELD, "BLOCKED")))
        assertTrue(EffectProof.holds(JSONObject(EffectProof.add("{}", EffectProof.READ_ONLY))))
        assertEquals("{}", EffectProof.add("{}", null))
    }
}
