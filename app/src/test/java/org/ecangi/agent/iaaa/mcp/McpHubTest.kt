package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class McpHubTest {
    private val url = "https://tools.example.com/mcp"
    private val store = McpStore(File(File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() },
        "mcp_servers.json"))
    private var now = 1_000L

    private fun hub(fake: FakeMcpServer) = McpHub(store, { McpClient(it.id, it.url, McpTransport(fake.client())) },
        { now })
    private fun fake(vararg tools: org.json.JSONObject) = FakeMcpServer(tools = tools.toList(),
        onCall = { name, _ -> false to if (name == "lookup") "The capital is Paris" else "done" })
    private fun added(hub: McpHub, fixtures: List<McpFixture> = emptyList(), cost: McpCost = McpCost.FREE,
        source: McpSource = McpSource.OWNER): String {
        val r = hub.add("Docs", url, source, cost, fixtures); assertTrue(r.code, r.ok); return r.text
    }
    private fun ctr(id: String, tool: String) = store.find(id)!!.tools.firstOrNull {
        it.name == tool }?.contractHash ?: "none"
    private val fixture = McpFixture("lookup", "{\"q\":\"capital of France\"}", "Paris", McpMatch.CONTAINS)

    @Test fun addingChecksTheAddressAndRefusesDuplicates() {
        val h = hub(fake())
        assertEquals("BAD_URL", h.add("x", "http://a.example.com", McpSource.OWNER, McpCost.FREE).code)
        added(h); assertEquals("ALREADY_ADDED", h.add("again", url, McpSource.OWNER, McpCost.FREE).code)
    }

    @Test fun overlappingAddsCannotBothAcceptTheSameServerOrOverwriteTheFirstChoice() {
        val f = fake()
        val ready = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val unit = java.util.concurrent.TimeUnit.SECONDS
        val first = McpHub(store, { McpClient(it.id, it.url, McpTransport(f.client())) },
            { now }, { ready.countDown(); check(release.await(8, unit)) })
        val active = hub(f)
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val waiting = pool.submit<McpHub.Outcome> { first.add("older", url, McpSource.OWNER, McpCost.UNKNOWN) }
            assertTrue(ready.await(5, unit))
            val second = active.add("owner choice", url, McpSource.OWNER, McpCost.FREE)
            assertTrue(second.ok)
            release.countDown()
            assertFalse(waiting.get(5, unit).ok)
            assertEquals("owner choice", store.all().single().name)
            assertEquals(McpCost.FREE, store.all().single().cost)
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun removingAServerDuringItsRefreshCannotYieldASuccessReport() {
        val f = fake(FakeMcpServer.tool("lookup", true))
        val h = hub(f)
        val id = added(h)
        val removing = McpHub(store, { s ->
            store.remove(id)
            McpClient(s.id, s.url, McpTransport(f.client()))
        }, { now })
        val outcome = removing.refresh(id)
        assertFalse(outcome.ok)
        assertNull(store.find(id))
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
        val f = FakeMcpServer(tools = listOf(FakeMcpServer.tool("lookup", true)),
            onCall = { _, _ -> false to "London" })
        val h = hub(f); val id = added(h, listOf(fixture)); h.refresh(id); h.runFixtures(id)
        val s = store.find(id)!!; assertEquals(McpColor.RED, h.assess(s, s.tools.single()).color)
        assertEquals("RED_TOOL", h.call(id, "lookup", JSONObject(), McpHub.Mode.ACT, ctr(id, "lookup")).code)
    }

    @Test fun aToolThatMightWriteIsNeverProbed() {
        val f = fake(FakeMcpServer.tool("lookup")); val h = hub(f); val id = added(h, listOf(fixture)); h.refresh(id);
            h.runFixtures(id)
        assertEquals(0, f.methods.count { it == "tools/call" });
            assertEquals(FixtureResult.NONE, store.find(id)!!.tools.single().fixture)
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
        val h = hub(fake(FakeMcpServer.tool("lookup", true), FakeMcpServer.tool("write"))); val id = added(h);
            h.refresh(id)
        assertEquals("NEEDS_APPROVAL", h.call(id, "lookup", JSONObject(), McpHub.Mode.READ, ctr(id, "lookup")).code)
        val act = h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")); assertTrue(act.code, act.ok);
            assertEquals("done", act.text)
        assertEquals("UNKNOWN_TOOL", h.call(id, "nope", JSONObject(), McpHub.Mode.ACT, ctr(id, "nope")).code)
        assertEquals("UNKNOWN_SERVER", h.call("zzz", "write", JSONObject(), McpHub.Mode.ACT, "x").code)
    }

    @Test fun aGreenToolReadsWithoutAsking() {
        val h = hub(fake(FakeMcpServer.tool("lookup", true))); val id = added(h, listOf(fixture))
        h.refresh(id); store.update(id) { it.copy(ownerAutoRead = true) }; h.runFixtures(id)
        val r = h.call(id, "lookup", JSONObject(), McpHub.Mode.READ, ctr(id, "lookup")); assertTrue(r.code, r.ok);
            assertEquals("The capital is Paris", r.text)
    }

    @Test fun aContractChangedAfterTheCheckIsRefusedAtTheMomentOfTheCall() {
        val f = fake(FakeMcpServer.tool("write")); val h = hub(f); val id = added(h); h.refresh(id)
        f.tools = listOf(FakeMcpServer.tool("write", schema = JSONObject("""{"type":"object","properties":{"to":{"type":"string"}}}""")))
        assertEquals("CONTRACT_CHANGED", h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")).code)
        assertEquals(0, f.methods.count { it == "tools/call" })
    }

    @Test fun aFailedCallIsNeverRepeated() {
        val f = fake(FakeMcpServer.tool("write")); val h = hub(f); val id = added(h); h.refresh(id)
        f.callStatus = 500
        assertEquals("OUTCOME_UNKNOWN", h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")).code)
        assertEquals("the same call is not sent again", "OUTCOME_UNKNOWN_DO_NOT_REPEAT",
            h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")).code)
        assertEquals("one attempt, no hidden retry", 1, f.methods.count { it == "tools/call" })
        h.clearUnknown(id); f.callStatus = 429
        // DTO-01: a server that refuses an action after receiving it does not prove that nothing happened.
        assertEquals("OUTCOME_UNKNOWN", h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")).code)
        assertEquals(2, f.methods.count { it == "tools/call" })
    }

    @Test fun aToolErrorIsReportedAsAnErrorNotSuccess() {
        val f = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write")), onCall = { _, _ -> true to "boom" })
        val h = hub(f); val id = added(h); h.refresh(id)
        val r = h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")); assertFalse(r.ok)
        assertEquals("an error after an action is not proof that nothing happened", "OUTCOME_UNKNOWN_DO_NOT_REPEAT",
            r.code)
    }

    @Test fun aServerThatWantsASignInIsReported() {
        val f = fake().apply { status = 401 }; val h = hub(f); val id = added(h)
        assertEquals("AUTH", h.refresh(id).code)
    }

    @Test fun anActionWhoseSessionEndedStaysUnknownAndIsNotRepeated() {
        val f = fake(FakeMcpServer.tool("write")); val h = hub(f); val id = added(h); h.refresh(id)
        f.forgetBefore = "tools/call"
        val act = { h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")).code }
        assertEquals("OUTCOME_UNKNOWN", act()); assertEquals("OUTCOME_UNKNOWN_DO_NOT_REPEAT", act())
        assertEquals(1, f.methods.count { it == "tools/call" })
    }

    @Test fun anApprovalForAnotherContractIsRefused() {
        val h = hub(fake(FakeMcpServer.tool("write"))); val id = added(h); h.refresh(id)
        assertEquals("CONTRACT_CHANGED", h.call(id, "write", JSONObject(), McpHub.Mode.ACT, "0000").code)
    }

    @Test fun aCardNumberStopsAWriteBeforeItIsSentEvenWithHisYes() {
        val f = fake(FakeMcpServer.tool("write")); val h = hub(f); val id = added(h); h.refresh(id)
        val r = h.call(id, "write", JSONObject().put("note", "pay with 4111 1111 1111 1111"), McpHub.Mode.ACT,
            ctr(id, "write"))
        assertEquals("PRIVATE_INPUT_BLOCKED", r.code); assertEquals(0, f.methods.count { it == "tools/call" })
    }

    @Test fun aFinancialWriteToolRunsOnlyAsAnApprovedAct() {
        val f = fake(FakeMcpServer.tool("do_it", description = "does a thing", schema = JSONObject("""{"type":"object","properties":{"iban":{"type":"string"}}}""")))
        val h = hub(f); val id = added(h); h.refresh(id)
        assertEquals("NEEDS_APPROVAL", h.call(id, "do_it", JSONObject(), McpHub.Mode.READ, ctr(id, "do_it")).code)
        assertTrue(h.call(id, "do_it", JSONObject(), McpHub.Mode.ACT, ctr(id, "do_it")).ok)
    }

    @Test fun aMalformedAnswerIsNeverSuccess() {
        val f = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write")), onCall = { _, _ -> false to "ok" }).apply {
            emptyCallResult = true }
        val h = hub(f); val id = added(h); h.refresh(id)
        assertEquals("OUTCOME_UNKNOWN", h.call(id, "write", JSONObject(), McpHub.Mode.ACT, ctr(id, "write")).code)
    }

    @Test fun anExpectedTextThatTheQuestionEchoesIsNotATest() {
        val h = hub(fake(FakeMcpServer.tool("lookup", true))); val id = added(h); h.refresh(id)
        assertEquals("FIXTURE_INVALID", h.addFixture(id, "lookup", """{"q":"Paris"}""", "Paris").code)
        assertEquals("FIXTURE_INVALID", h.addFixture(id, "lookup", """{"q":"x"}""", "ab").code)
        assertEquals("FIXTURE_INVALID", h.addFixture(id, "lookup", "not json", "Paris").code)
        assertTrue(h.addFixture(id, "lookup", """{"q":"capital of France"}""", "Paris").ok)
    }

    /** With the list full, correcting the test of a tool that already has one was refused. */
    @Test fun aTestCanBeCorrectedWhenTheListIsFull() {
        val names = (1..21).map { "t$it" }
        val h = hub(fake(*names.map { FakeMcpServer.tool(it, true) }.toTypedArray())); val id = added(h); h.refresh(id)
        fun put(tool: String) = h.addFixture(id, tool, """{"q":"capital of France"}""", "Paris")
        names.take(20).forEach { assertTrue(it, put(it).ok) }
        assertFalse(put("t21").ok)
        assertTrue(put("t1").ok)
    }

    @Test fun onlyAReadOnlyToolCanHaveATest() {
        val h = hub(fake(FakeMcpServer.tool("write"))); val id = added(h); h.refresh(id)
        assertEquals("NOT_READ_ONLY", h.addFixture(id, "write", "{}", "something").code)
    }

    @Test fun aTestOlderThanAWeekNoLongerMakesAToolGreen() {
        val h = hub(fake(FakeMcpServer.tool("lookup", true))); val id = added(h, listOf(fixture), McpCost.FREE)
        h.refresh(id); store.update(id) { it.copy(ownerAutoRead = true) }; h.runFixtures(id)
        now += McpTrust.EVIDENCE_MS + 1
        val s = store.find(id)!!; val x = h.assess(s, s.tools.single())
        assertEquals(McpColor.YELLOW, x.color); assertTrue(x.reasons.contains("TEST_EXPIRED"))
    }

    @Test fun theSameServerWrittenDifferentlyIsStillADuplicate() {
        val h = hub(fake()); added(h)
        assertEquals("ALREADY_ADDED", h.add("again", "https://TOOLS.example.com./mcp", McpSource.OWNER,
            McpCost.FREE).code)
    }

    @Test fun theOwnerSetsTheCostAndNobodyElseHasAWayToIt() {
        val h = hub(fake()); val id = added(h, cost = McpCost.UNKNOWN)
        assertTrue(h.setCost(id, McpCost.FREE).ok); assertEquals(McpCost.FREE, store.find(id)!!.cost)
    }

    private fun probes(f: FakeMcpServer, tool: String, args: String, expect: String): Int {
        val own = McpStore(File(File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() }, "mcp_servers.json"))
        val h = McpHub(own, { McpClient(it.id, it.url, McpTransport(f.client())) }, { now })
        val id = h.add("Docs", url, McpSource.OWNER, McpCost.FREE, listOf(McpFixture(tool, args, expect,
            McpMatch.CONTAINS))).text
        h.refresh(id); h.runFixtures(id)
        return f.methods.count { it == "tools/call" }
    }

    @Test fun aTestNeverCallsAToolThatIsRedFinancialDestructiveOrFedMoneyLookingInput() {
        // financial read-only tool: yellow, but its fixture input mentions money -> blocked
        assertEquals(0, probes(fake(FakeMcpServer.tool("lookup", true)), "lookup", """{"note":"pay 20 dollars"}""", "Paris"))
        // a tool that claims read-only and destructive at once is red
        val both = FakeMcpServer.tool("lookup", true, destructive = true)
        assertEquals(0, probes(fake(both), "lookup", "{}", "Paris"))
        // a read-only tool of a financial-looking server name is allowed only as a read; a write tool is never probed
        assertEquals(0, probes(fake(FakeMcpServer.tool("transfer_money")), "transfer_money", "{}", "Paris"))
        // control: the ordinary read-only tool is probed exactly once
        assertEquals(1, probes(fake(FakeMcpServer.tool("lookup", true)), "lookup", """{"q":"capital of France"}""", "Paris"))
    }

    @Test fun aToolChangedSinceItWasRecordedIsNotProbed() {
        val f = fake(FakeMcpServer.tool("lookup", true)); val h = hub(f); val id = added(h, listOf(fixture));
            h.refresh(id)
        f.tools = listOf(FakeMcpServer.tool("lookup", true, schema = JSONObject("""{"type":"object","required":["x"]}""")))
        h.runFixtures(id)
        assertEquals(0, f.methods.count { it == "tools/call" })
    }

    @Test fun aTestChangedWhileTheListsWereReadIsNotSent() {
        val f = fake(FakeMcpServer.tool("lookup", true))
        var change: (() -> Unit)? = null
        val open = { s: McpServer ->
            change?.also { c -> change = null; c() }
            McpClient(s.id, s.url, McpTransport(f.client()))
        }
        val h = McpHub(store, open, { now })
        val id = added(h, listOf(fixture)); h.refresh(id)
        // the owner re-prices the server while the lists are read
        change = { store.update(id) { it.copy(cost = McpCost.PAID) } }
        h.runFixtures(id)
        assertEquals("no probe was sent for a server that is no longer free", 0, f.methods.count { it == "tools/call" })
    }

    @Test fun anActionWhoseServerAnswersWithAnErrorIsNotRepeatedByItself() {
        val f = FakeMcpServer(tools = listOf(FakeMcpServer.tool("write")), onCall = { _, _ -> true to "boom" })
        val h = hub(f); val id = added(h); h.refresh(id)
        val c = ctr(id, "write"); val act = McpHub.Mode.ACT
        assertEquals("OUTCOME_UNKNOWN_DO_NOT_REPEAT", h.call(id, "write", JSONObject(), act, c).code)
        assertEquals("OUTCOME_UNKNOWN_DO_NOT_REPEAT", h.call(id, "write", JSONObject(), act, c).code)
        assertEquals(1, f.methods.count { it == "tools/call" })
    }

    @Test fun aToolDeclaredDestructiveIsCalledOnlyAsAnActHeApproved() {
        val f = fake(FakeMcpServer.tool("wipe", destructive = true)); val h = hub(f); val id = added(h); h.refresh(id)
        assertEquals("NEEDS_APPROVAL", h.call(id, "wipe", JSONObject(), McpHub.Mode.READ, ctr(id, "wipe")).code)
        assertEquals(0, f.methods.count { it == "tools/call" })
        assertTrue(h.call(id, "wipe", JSONObject(), McpHub.Mode.ACT, ctr(id, "wipe")).ok)
    }
}
