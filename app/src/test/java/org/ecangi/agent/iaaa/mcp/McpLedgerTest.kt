package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class McpLedgerTest {
    private val url = "https://tools.example.com/mcp"
    private val store = McpStore(File(File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() }, "s.json"))
    private val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write")), onCall = { _, _ -> false to "done" })
    private val ledger = McpLedger(store) { 1_000L }
    private fun client() = McpClient("s", url, McpTransport(fake.client())).also { it.initialize() }
    private fun server(): String {
        val id = "s1"; store.put(McpServer(id, "Docs", url, McpSource.OWNER, McpCost.FREE)); return id
    }

    private fun codeOf(block: () -> Unit): String {
        try { block() } catch (e: McpFailure) { return e.code }
        fail("expected a failure"); return ""
    }

    @Test fun anAnsweredCallLeavesNothingBehind() {
        val id = server(); ledger.send(id, "write", JSONObject(), client())
        assertTrue(ledger.unresolved(id).isEmpty())
    }

    @Test fun aLostReplyStaysRecordedAndTheSameCallIsNotSentAgain() {
        val id = server(); fake.callStatus = 500
        assertEquals("OUTCOME_UNKNOWN", codeOf { ledger.send(id, "write", JSONObject(), client()) })
        assertEquals(1, ledger.unresolved(id).size)
        fake.callStatus = null
        assertEquals("OUTCOME_UNKNOWN_DO_NOT_REPEAT", codeOf { ledger.send(id, "write", JSONObject(), client()) })
        assertEquals("one request only", 1, fake.methods.count { it == "tools/call" })
    }

    @Test fun clearingOneExactItemAllowsOnlyThatCallAgain() {
        val id = server(); fake.callStatus = 500
        codeOf { ledger.send(id, "write", JSONObject().put("a", 1), client()) }
        codeOf { ledger.send(id, "write", JSONObject().put("a", 2), client()) }
        val first = ledger.unresolved(id).first()
        assertTrue(ledger.clear(id, first.key)); assertEquals(1, ledger.unresolved(id).size)
        assertTrue(ledger.clear(id)); assertTrue(ledger.unresolved(id).isEmpty())
        assertFalse(ledger.clear("zzz"))
    }

    @Test fun anUnknownServerIsRefusedBeforeAnythingIsSent() {
        assertEquals("UNKNOWN_SERVER", codeOf { ledger.send("zzz", "write", JSONObject(), client()) })
        assertEquals(0, fake.methods.count { it == "tools/call" })
    }

    @Test fun theLimitOfUnresolvedCallsStopsNewSends() {
        val id = server(); fake.callStatus = 500
        repeat(McpLedger.MAX_UNRESOLVED) { codeOf { ledger.send(id, "write", JSONObject().put("n", it), client()) } }
        val before = fake.methods.count { it == "tools/call" }
        assertEquals("UNRESOLVED_LIMIT", codeOf { ledger.send(id, "write", JSONObject().put("n", "new"), client()) })
        assertEquals(before, fake.methods.count { it == "tools/call" })
    }

    @Test fun anErrorFromTheServerAfterAnActionStaysUnresolved() {
        val errors = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write")), onCall = { _, _ -> true to "boom" })
        val c = McpClient("s", url, McpTransport(errors.client())).also { it.initialize() }
        val id = server()
        assertTrue(ledger.send(id, "write", JSONObject(), c).isError)
        assertEquals("an error does not prove that nothing happened", 1, ledger.unresolved(id).size)
        assertEquals("OUTCOME_UNKNOWN_DO_NOT_REPEAT", codeOf { ledger.send(id, "write", JSONObject(), c) })
    }

    @Test fun anErrorFromAReadOnlyProbeIsCertainAndLeavesNothingBehind() {
        val tools = listOf(FakeMcpServer.tool("lookup", true))
        val errors = FakeMcpServer(tools = tools, onCall = { _, _ -> true to "boom" })
        val c = McpClient("s", url, McpTransport(errors.client())).also { it.initialize() }
        val id = server()
        assertTrue(ledger.send(id, "lookup", JSONObject(), c, certainIfError = true).isError)
        assertTrue(ledger.unresolved(id).isEmpty())
    }
}
