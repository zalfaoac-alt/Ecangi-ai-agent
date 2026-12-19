package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class McpHubTest {
    private val url = "https://tools.example.com/mcp"
    private val store = McpStore(File(File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() }, "mcp_servers.json"))
    private var now = 1_000L

    private fun hub(fake: FakeMcpServer) = McpHub(store, { McpClient(it.id, it.url, McpTransport(fake.client())) }, { now })
    private fun fake(vararg tools: org.json.JSONObject) = FakeMcpServer(tools = tools.toList(),
        onCall = { name, _ -> false to if (name == "lookup") "The capital is Paris" else "done" })
    private fun added(hub: McpHub, fixtures: List<McpFixture> = emptyList(), cost: McpCost = McpCost.FREE, source: McpSource = McpSource.OWNER): String {
        val r = hub.add("Docs", url, source, cost, fixtures); assertTrue(r.code, r.ok); return r.text
    }
    private val fixture = McpFixture("lookup", "{\"q\":\"capital of France\"}", "Paris")

    @Test fun addingChecksTheAddressAndRefusesDuplicates() {
        val h = hub(fake())
        assertEquals("BAD_URL", h.add("x", "http://a.example.com", McpSource.OWNER, McpCost.FREE).code)
        added(h); assertEquals("ALREADY_ADDED", h.add("again", url, McpSource.OWNER, McpCost.FREE).code)
    }

    @Test fun refreshRecordsEveryToolAndAnUnreachableServerIsReportedHonestly() {
        val f = fake(FakeMcpServer.tool("lookup", true), FakeMcpServer.tool("write"))
        val h = hub(f); val id = added(h)
        assertTrue(h.refresh(id).ok); assertEquals(listOf("lookup", "write"), store.find(id)!!.tools.map { it.name })
        f.status = 500
        val failed = h.refresh(id); assertFalse(failed.ok); assertEquals("HTTP_500", store.find(id)!!.lastError)
        assertEquals("tools are kept, not erased, when a check fails", 2, store.find(id)!!.tools.size)
    }

    @Test fun aPassedKnownAnswerTestMakesAFreeAllowedReadOnlyToolGreen() {
        val h = hub(fake(FakeMcpServer.tool("lookup", true))); val id = added(h, listOf(fixture))
        h.refresh(id); store.update(id) { it.copy(ownerAutoRead = true) }
        assertEquals("TESTED", h.runFixtures(id).code)
        val s = store.find(id)!!; assertEquals(McpColor.GREEN, h.assess(s, s.tools.single()).color)
    }

    @Test fun aWrongAnswerFailsTheToolAndMakesItRed() {
        val f = FakeMcpServer(tools = listOf(FakeMcpServer.tool("lookup", true)), onCall = { _, _ -> false to "London" })
        val h = hub(f); val id = added(h, listOf(fixture)); h.refresh(id); h.runFixtures(id)
        val s = store.find(id)!!; assertEquals(McpColor.RED, h.assess(s, s.tools.single()).color)
        assertEquals("RED_TOOL", h.call(id, "lookup", JSONObject(), McpHub.Mode.ACT).code)
    }

    @Test fun aToolThatMightWriteIsNeverProbed() {
        val f = fake(FakeMcpServer.tool("lookup")); val h = hub(f); val id = added(h, listOf(fixture)); h.refresh(id); h.runFixtures(id)
        assertEquals(0, f.methods.count { it == "tools/call" }); assertEquals(FixtureResult.NONE, store.find(id)!!.tools.single().fixture)
    }

    @Test fun aChangedContractForgetsTheEarlierTest() {
        val f = fake(FakeMcpServer.tool("lookup", true)); val h = hub(f); val id = added(h, listOf(fixture))
        h.refresh(id); h.runFixtures(id); assertEquals(FixtureResult.PASS, store.find(id)!!.tools.single().fixture)
        f.tools = listOf(FakeMcpServer.tool("lookup", true, schema = JSONObject("""{"type":"object","required":["new"]}""")))
        h.refresh(id)
        val t = store.find(id)!!.tools.single(); assertEquals(FixtureResult.NONE, t.fixture); assertNull(t.verifiedHash)
    }

    @Test fun anUnchangedContractKeepsItsTest() {
        val f = fake(FakeMcpServer.tool("lookup", true)); val h = hub(f); val id = added(h, listOf(fixture))
        h.refresh(id); h.runFixtures(id); h.refresh(id)
        assertEquals(FixtureResult.PASS, store.find(id)!!.tools.single().fixture)
    }

    @Test fun readingNeedsGreenAndActingAcceptsYellow() {
        val h = hub(fake(FakeMcpServer.tool("lookup", true), FakeMcpServer.tool("write"))); val id = added(h); h.refresh(id)
        assertEquals("NEEDS_APPROVAL", h.call(id, "lookup", JSONObject(), McpHub.Mode.READ).code)
        val act = h.call(id, "write", JSONObject(), McpHub.Mode.ACT); assertTrue(act.code, act.ok); assertEquals("done", act.text)
        assertEquals("UNKNOWN_TOOL", h.call(id, "nope", JSONObject(), McpHub.Mode.ACT).code)
        assertEquals("UNKNOWN_SERVER", h.call("zzz", "write", JSONObject(), McpHub.Mode.ACT).code)
    }

    @Test fun aGreenToolReadsWithoutAsking() {
        val h = hub(fake(FakeMcpServer.tool("lookup", true))); val id = added(h, listOf(fixture))
        h.refresh(id); store.update(id) { it.copy(ownerAutoRead = true) }; h.runFixtures(id)
        val r = h.call(id, "lookup", JSONObject(), McpHub.Mode.READ); assertTrue(r.code, r.ok); assertEquals("The capital is Paris", r.text)
    }

    @Test fun aContractChangedAfterTheCheckIsRefusedAtTheMomentOfTheCall() {
        val f = fake(FakeMcpServer.tool("write")); val h = hub(f); val id = added(h); h.refresh(id)
        f.tools = listOf(FakeMcpServer.tool("write", schema = JSONObject("""{"type":"object","properties":{"to":{"type":"string"}}}""")))
        assertEquals("CONTRACT_CHANGED", h.call(id, "write", JSONObject(), McpHub.Mode.ACT).code)
        assertEquals(0, f.methods.count { it == "tools/call" })
    }

    @Test fun aFailedCallIsNeverRepeated() {
        val f = fake(FakeMcpServer.tool("write")); val h = hub(f); val id = added(h); h.refresh(id)
        f.callStatus = 500
        assertEquals("HTTP_500", h.call(id, "write", JSONObject(), McpHub.Mode.ACT).code)
        f.callStatus = 429
        assertEquals("RATE_LIMITED", h.call(id, "write", JSONObject(), McpHub.Mode.ACT).code)
        assertEquals("one attempt per call, no hidden retry", 2, f.methods.count { it == "tools/call" })
    }

    @Test fun aToolErrorIsReportedAsAnErrorNotSuccess() {
        val f = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write")), onCall = { _, _ -> true to "boom" })
        val h = hub(f); val id = added(h); h.refresh(id)
        val r = h.call(id, "write", JSONObject(), McpHub.Mode.ACT); assertFalse(r.ok); assertEquals("TOOL_ERROR", r.code)
    }

    @Test fun aServerThatWantsASignInIsReported() {
        val f = fake().apply { status = 401 }; val h = hub(f); val id = added(h)
        assertEquals("AUTH", h.refresh(id).code)
    }
}
