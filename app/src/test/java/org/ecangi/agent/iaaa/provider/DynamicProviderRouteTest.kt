package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicProviderRouteTest {
    private val calls = mutableListOf<String>()
    private fun candidate(name: String, routing: FreeFirstRoute.Routing = FreeFirstRoute.Routing(name, dynamic = true),
                          ready: () -> Boolean = { true }, fits: (JSONArray, JSONArray, String) -> Boolean = { _, _,
                              _ -> true },
                          answer: suspend (JSONArray, JSONArray, String) -> ModelTurn) =
        FreeFirstRoute.Candidate(name, ready, object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls += name
                return answer(messages, tools, toolChoice)
            }
        }, routing, fits = fits)

    private fun route(vararg providers: FreeFirstRoute.Candidate) =
        FreeFirstRoute({ true }, { false }, { emptyList() }, { "No approved provider" },
            dynamicCandidates = { providers.toList() })
    private suspend fun use(route: FreeFirstRoute, history: JSONArray = JSONArray(), tools: JSONArray = JSONArray()) =
        route.attempt(history, tools, "auto")

    @Test fun freeBeforePaidAndReturnToFreeOnNextRun() = runBlocking {
        var available = false
        val paid = candidate("paid", FreeFirstRoute.Routing("paid", paid = true, dynamic = true)) { _, _, _ ->
            ModelTurn("paid") }
        val free = candidate("free", ready = { available }) { _, _, _ -> ModelTurn("free") }
        val running = route(paid, free)
        assertEquals("paid", use(running)?.content)
        available = true
        assertEquals("free", use(running)?.content)
        assertEquals("free", use(route(paid, free))?.content)
        assertEquals(listOf("paid", "free", "free"), calls)
    }

    @Test fun rejectedQuotaGroupReturnsAfterObservedRecoveryWithinSameRoute() = runBlocking {
        var recovered = true
        var secondAvailable = true
        val a = candidate("free-a", FreeFirstRoute.Routing("free-a", dynamic = true, quotaGroup = "a"), ready = {
            recovered }) { _, _, _ ->
            if (calls.count { it == "free-a" } == 1) {
                recovered = false
                throw CompatibleHttpError(429, true, true)
            }
            ModelTurn("recovered")
        }
        val b = candidate("free-b", FreeFirstRoute.Routing("free-b", dynamic = true, quotaGroup = "b"), ready = {
            secondAvailable }) { _, _, _ ->
            if (calls.count { it == "free-b" } == 1) ModelTurn("free-b")
            else { secondAvailable = false; throw CompatibleHttpError(429, true, true) }
        }
        val paid = candidate("paid", FreeFirstRoute.Routing("paid", paid = true, dynamic = true)) { _, _, _ ->
            ModelTurn("paid") }
        val running = route(a, b, paid)
        assertEquals("free-b", use(running)?.content)
        assertEquals("paid", use(running)?.content)
        recovered = true
        assertEquals("recovered", use(running)?.content)
        assertEquals(listOf("free-a", "free-b", "free-b", "paid", "free-a"), calls)
    }

    @Test fun exhaustedGroupRemainsHeldUntilBoundedCooldownAndThenReturns() = runBlocking {
        var now = 0L
        val a = candidate("A", FreeFirstRoute.Routing("A", dynamic = true, quotaGroup = "shared")) { _, _, _ ->
            if (now < 900_000L) throw CompatibleHttpError(429, true, true) else ModelTurn("free")
        }
        val sameGroup = candidate("A2", FreeFirstRoute.Routing("A2", dynamic = true, quotaGroup = "shared")) { _, _,
            _ -> ModelTurn("wrong") }
        val paid = candidate("paid", FreeFirstRoute.Routing("paid", paid = true, dynamic = true)) { _, _, _ ->
            ModelTurn("paid") }
        val r = DynamicProviderRoute({ true }, { false }, { listOf(a, sameGroup, paid) }, {"unavailable"}, { now })
        assertEquals("paid", r.attempt(JSONArray(), JSONArray(), "auto")?.content)
        now = 899_999
        assertEquals("paid", r.attempt(JSONArray(), JSONArray(), "auto")?.content)
        now++
        assertEquals("free", r.attempt(JSONArray(), JSONArray(), "auto")?.content)
        assertEquals(listOf("A", "paid", "paid", "A"), calls)
    }

    @Test fun configuredPaidPrimaryReturnsToPreviouslyExhaustedDynamicFree() = runBlocking {
        var ready = true
        val a = candidate("A", ready = { ready }) { _, _, _ ->
            if (calls.size == 1) { ready = false; throw CompatibleHttpError(429, true, true) }
            ModelTurn("free")
        }
        val route = FreeFirstRoute({ true }, { true }, { emptyList() }, {"unavailable"}, { listOf(a) })
        assertNull(use(route)); assertTrue(route.usingPaid)
        assertNull(use(route)); assertTrue(route.usingPaid)
        ready = true
        assertEquals("free", use(route)?.content); assertFalse(route.usingPaid)
        assertEquals(listOf("A", "A"), calls)
    }

    @Test fun definiteRejectionSwitchesToAnotherQualifiedFreeBeforePaid() = runBlocking {
        val first = candidate("first") { _, _, _ -> throw CompatibleHttpError(429, true, true) }
        val second = candidate("second") { _, _, _ -> ModelTurn("ok") }
        val paid = candidate("paid", FreeFirstRoute.Routing("paid", paid = true, dynamic = true)) { _, _, _ ->
            ModelTurn("paid") }
        assertEquals("ok", use(route(paid, first, second))?.content)
        assertEquals(listOf("first", "second"), calls)
    }

    @Test fun exhaustedCredentialQuotaIsNotRetriedThroughAnotherModelOnSameKey() = runBlocking {
        val a = candidate("model-a", FreeFirstRoute.Routing("model-a", dynamic = true, quotaGroup = "account-a")) { _,
            _, _ -> throw CompatibleHttpError(429, true, true) }
        val b = candidate("model-b", FreeFirstRoute.Routing("model-b", dynamic = true, quotaGroup = "account-a")) { _,
            _, _ -> ModelTurn("wrong") }
        val c = candidate("model-c", FreeFirstRoute.Routing("model-c", dynamic = true, quotaGroup = "account-b")) { _,
            _, _ -> ModelTurn("ok") }
        assertEquals("ok", use(route(a, b, c))?.content)
        assertEquals(listOf("model-a", "model-c"), calls)
    }

    @Test fun safePredispatchFailureCanUseAuthorizedPaidButAmbiguousFailureCannot() = runBlocking {
        val first = candidate("first") { _, _, _ -> throw ProviderNotDispatched() }
        val paid = candidate("paid", FreeFirstRoute.Routing("paid", paid = true, dynamic = true)) { _, _, _ ->
            ModelTurn("ok") }
        assertEquals("ok", use(route(first, paid))?.content)
        val uncertain = candidate("uncertain") { _, _, _ -> throw java.io.IOException("after dispatch") }
        assertTrue(runCatching { use(route(uncertain, paid)) }.exceptionOrNull() is java.io.IOException)
        assertEquals(listOf("first", "paid", "uncertain"), calls)
    }

    @Test fun switchedTaskReceivesExistingContextButCannotReplayExternalTool() = runBlocking {
        var first = true
        val a = candidate("A") { _, _, _ ->
            if (first) { first = false; ModelTurn("first") } else throw CompatibleHttpError(429, true, true)
        }
        val history = JSONArray().put(JSONObject().put("role", "system").put("content", "memory"))
            .put(JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(JSONObject()
                .put("id", "previous").put("function", JSONObject().put("name", "external").put("arguments", "{}")))))
            .put(JSONObject().put("role", "tool").put("tool_call_id", "previous").put("content", "already performed"))
        val b = candidate("B") { messages, tools, choice ->
            assertEquals(history.toString(), messages.toString())
            assertEquals(0, tools.length())
            assertEquals("none", choice)
            ModelTurn("preserved")
        }
        val r = route(a, b)
        use(r)
        assertEquals("preserved", use(r, history, JSONArray().put(JSONObject().put("type", "function")))?.content)
        assertEquals(listOf("A", "A", "B"), calls)
    }

    @Test fun executorVerifiedHistoryAllowsOnlyNewIdempotentReadAfterHandoff() = runBlocking {
        val history = JSONArray().put(JSONObject().put("role", "system").put("content", "private memory")).put(
            JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(JSONObject().put("id", "done")
                .put("function", JSONObject().put("name", "external").put("arguments", "{}"))))).put(
            JSONObject().put("role", "tool").put("tool_call_id", "done").put("content", "verified receipt"))
        val tools = JSONArray().put(JSONObject().put("function", JSONObject().put("name", "external")))
            .put(JSONObject().put("function", JSONObject().put("name", "recall")))
        val a = candidate("A") { _, _, _ -> throw ProviderNotDispatched() }
        val b = candidate("B") { retained, offered, choice ->
            assertEquals(history.toString(), retained.toString())
            assertEquals(1, offered.length())
            assertEquals("recall", offered.getJSONObject(0).getJSONObject("function").getString("name"))
            assertEquals("auto", choice)
            ModelTurn(null, listOf(NativeToolCall("new", "recall", "{\"query\":\"next\"}")))
        }
        val r = route(a, b)
        kotlinx.coroutines.withContext(HandoffReadScope(history.toString(), setOf("recall"), setOf("done"))) {
            assertEquals("recall", use(r, history, tools)?.toolCalls?.single()?.name)
        }
        assertEquals(listOf("A", "B"), calls)
    }

    @Test fun handoffRejectsRepeatedReadWithDifferentIdOrReorderedArguments() = runBlocking {
        val args = "{\"a\":1,\"b\":2}"
        val history = JSONArray().put(JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(
            JSONObject().put("id", "old").put("function", JSONObject().put("name", "recall").put("arguments", args)))))
            .put(JSONObject().put("role", "tool").put("tool_call_id", "old").put("content", "done"))
        val tools = JSONArray().put(JSONObject().put("function", JSONObject().put("name", "recall")))
        val b = candidate("B") { _, _, _ ->
            ModelTurn(null, listOf(NativeToolCall("new", "recall", "{\"b\":2,\"a\":1}")))
        }
        kotlinx.coroutines.withContext(HandoffReadScope(history.toString(), setOf("recall"), setOf("old"))) {
            assertTrue(runCatching { use(route(b), history, tools) }.exceptionOrNull() is ProviderFailure.Unavailable)
        }
    }

    @Test fun hallucinatedToolAfterSwitchIsNeverReturnedToExecutor() = runBlocking {
        var first = true
        val a = candidate("A") { _, _, _ ->
            if (first) { first = false; ModelTurn("first") } else throw ProviderNotDispatched()
        }
        val b = candidate("B") { _, _, _ -> ModelTurn(null, listOf(NativeToolCall("duplicate", "external", "{}"))) }
        val r = route(a, b)
        use(r)
        val history = JSONArray().put(JSONObject().put("role", "tool").put("content", "done"))
        assertTrue(runCatching { use(r, history) }.exceptionOrNull() is ProviderFailure.Unavailable)
    }

    @Test fun contextIncompatibleCandidateIsNotContacted() = runBlocking {
        val small = candidate("small", fits = { _, _, _ -> false }) { _, _, _ -> ModelTurn("wrong") }
        val fits = candidate("fits") { _, _, _ -> ModelTurn("correct") }
        assertEquals("correct", use(route(small, fits))?.content)
        assertEquals(listOf("fits"), calls)
    }

    @Test fun revokeOrStopCannotBeTreatedAsOutage() = runBlocking {
        val p = candidate("paid", FreeFirstRoute.Routing("paid", paid = true, dynamic = true)) { _, _, _ -> ModelTurn(
            "not allowed") }
        val stopped = candidate("cancelled") { _, _, _ -> throw CancellationException("Stop") }
        assertTrue(runCatching { use(route(stopped, p)) }.exceptionOrNull() is CancellationException)
        val refusal = candidate("refusal") { _, _, _ -> throw CompatibleRefusal() }
        assertTrue(runCatching { use(route(refusal, p)) }.exceptionOrNull() is CompatibleRefusal)
        assertEquals(listOf("cancelled", "refusal"), calls)
    }

    private fun paid() = candidate("paid", FreeFirstRoute.Routing("paid", paid = true, dynamic = true)) { _, _, _ ->
        ModelTurn("paid") }

    @Test fun aServiceOutOfOrderLeadsToAnotherFreeOneButNeverToAPaidOne() = runBlocking {
        val down = candidate("down") { _, _, _ -> throw CompatibleHttpError(503) }
        assertEquals("ok", use(route(paid(), down, candidate("next") { _, _, _ -> ModelTurn("ok") }))?.content)
        assertEquals(listOf("down", "next"), calls)
        calls.clear()
        assertTrue(runCatching { use(route(paid(), down)) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(listOf("down"), calls)
    }

    @Test fun aPaidServiceIsLeftOnlyWhenItRefusedTheRequestItself() = runBlocking {
        fun costly(failure: Exception) =
            candidate("costly", FreeFirstRoute.Routing("costly", paid = true, dynamic = true)) {
                _, _, _ -> throw failure }
        for (lost in listOf(CompatibleHttpError(503, embedded = true), java.net.SocketTimeoutException("late")))
            assertTrue("a lost reply may have been paid for", runCatching { use(route(costly(lost), paid())) }
                .exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(listOf("costly", "costly"), calls)
        calls.clear()
        assertTrue("an outage may have been paid for", runCatching { use(route(costly(CompatibleHttpError(503)),
            paid())) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals("no other paid service", listOf("costly"), calls)
        assertEquals("a refusal cost nothing", "paid",
            use(route(costly(CompatibleHttpError(402)), paid()))?.content)
    }

    @Test fun afterAPaidOutageOnlyAFreeOneMayFollowForTheRestOfTheRun() = runBlocking {
        var now = 0L
        var paidWorks = true
        var freeFails = false
        var freeReady = false
        val costly = candidate("costly", FreeFirstRoute.Routing("costly", paid = true, dynamic = true)) { _, _, _ ->
            if (paidWorks) ModelTurn("costly") else throw CompatibleHttpError(503) }
        val free = candidate("free", ready = { freeReady }) { _, _, _ ->
            if (freeFails) throw CompatibleHttpError(429, true, true) else ModelTurn("free") }
        val route = DynamicProviderRoute({ true }, { true }, { listOf(costly, free, paid()) }, { "none" }, { now })
        val task = JSONArray().put(JSONObject().put("role", "tool").put("content", "done"))
        assertEquals("costly", route.attempt(JSONArray(), JSONArray(), "auto")?.content)
        paidWorks = false
        freeReady = true
        assertEquals("free", route.attempt(task, JSONArray(), "auto")?.content)
        freeFails = true
        paidWorks = true
        now = 60_001
        assertTrue("neither the paid ones nor his paid primary", runCatching {
            route.attempt(JSONArray(), JSONArray(), "auto") }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(listOf("costly", "costly", "free", "free"), calls)
    }

    @Test fun aMissingProofOfAFreePriceOpensNoOtherPaidServiceButAnotherFreeOne() = runBlocking {
        val unproven = candidate("unproven") { _, _, _ -> throw ProviderNotDispatched("no proof") }
        assertEquals("ok", use(route(unproven, paid(), candidate("next") { _, _, _ -> ModelTurn("ok") }))?.content)
        assertTrue(runCatching { use(route(unproven, paid())) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(listOf("unproven", "next", "unproven"), calls)
        val his = DynamicProviderRoute({ true }, { true }, { listOf(unproven, paid()) }, { "none" })
        assertNull("his paid primary, with his switch", his.attempt(JSONArray(), JSONArray(), "auto"))
    }

    @Test fun whenHisPaidPrimaryFailedNoOtherPaidServiceFollows() = runBlocking {
        var freeFails = false
        val free = candidate("free") { _, _, _ ->
            if (freeFails) throw CompatibleHttpError(429, true, true) else ModelTurn("free") }
        val route = DynamicProviderRoute({ true }, { true }, { listOf(free, paid()) }, { "none" })
        assertEquals("free", route.attempt(JSONArray(), JSONArray(), "auto", legacyPaid = true,
            paidFailed = true)?.content)
        freeFails = true
        assertNull(route.attempt(JSONArray(), JSONArray(), "auto"))
        assertEquals(listOf("free", "free"), calls)
    }

    @Test fun withoutANetworkNothingIsHeldAndTheRequestMayBeRepeated() = runBlocking {
        var offline = true
        val one = candidate("one") { _, _, _ -> if (offline) throw PhoneOffline() else ModelTurn("ok") }
        val r = route(one, paid())
        assertTrue(runCatching { use(r) }.exceptionOrNull() is PhoneOffline)
        offline = false
        assertEquals("ok", use(r)?.content)
        assertEquals(listOf("one", "one"), calls)
    }

    @Test fun hisPaidPrimaryAnswersWhenTheFreeOnesAreDownOrUsedUp() = runBlocking {
        var failure = CompatibleHttpError(503)
        val free = candidate("free") { _, _, _ -> throw failure }
        var now = 0L
        var consent = false
        val paidRoute = DynamicProviderRoute({ true }, { consent }, { listOf(free) }, { "none" }, { now })
        suspend fun next(paid: Boolean) = paidRoute.attempt(JSONArray(), JSONArray(), "auto", legacyPaid = paid)
        assertTrue("not without his switch", runCatching { next(false) }.exceptionOrNull()
            is ProviderFailure.Unavailable)
        consent = true
        now += 60_001
        assertNull("owner, 25 December 2026: down is enough", next(false))
        now += 60_001
        failure = CompatibleHttpError(429, true)
        assertTrue("a limit of this minute is not", runCatching { next(false) }.exceptionOrNull()
            is ProviderFailure.Unavailable)
        now += 60_001
        failure = CompatibleHttpError(429, true, true)
        assertNull("exhausted: his paid primary may answer", next(false))
        now += 900_001
        failure = CompatibleHttpError(503)
        assertNull("it goes on answering", next(true))
    }

    @Test fun aTaskThatChangedSomethingDoesNotMoveToThePaidPrimary() = runBlocking {
        val free = candidate("free") { _, _, _ -> throw CompatibleHttpError(503) }
        val task = JSONArray().put(JSONObject().put("role", "tool").put("content", "sent"))
        val route = DynamicProviderRoute({ true }, { true }, { listOf(free) }, { "none" })
        assertTrue(runCatching { route.attempt(task, JSONArray(), "auto") }.exceptionOrNull()
            is ProviderFailure.Unavailable)
    }

    @Test fun whenThePaidPrimaryFailsInATaskAFreeOneTakesOver() = runBlocking {
        var exhausted = true
        val free = candidate("free") { _, tools, _ ->
            if (exhausted) throw CompatibleHttpError(429, true, true) else ModelTurn("free " + tools.length()) }
        var now = 0L
        val paidRoute = DynamicProviderRoute({ true }, { true }, { listOf(free) }, { "none" }, { now })
        val task = JSONArray().put(JSONObject().put("role", "tool").put("content", "done"))
        val tools = JSONArray().put(JSONObject().put("function", JSONObject().put("name", "send")))
        assertNull(paidRoute.attempt(JSONArray(), tools, "auto"))
        exhausted = false
        now += 900_001
        assertNull("not while it works", paidRoute.attempt(task, tools, "auto", legacyPaid = true))
        assertEquals("and without the tools for changes", "free 0",
            paidRoute.attempt(task, tools, "auto", legacyPaid = true, paidFailed = true)?.content)
    }

    /** Once another model took over, the reviewer kept from before must not go on asking the first one. */
    @Test fun aReviewerOfAModelThatWasReplacedIsRefused() = runBlocking {
        var full = false
        val a = candidate("A") { _, _, _ -> if (full) throw CompatibleHttpError(429, definiteQuotaRejection = true,
            dailyQuotaExhausted = true) else ModelTurn("a") }
        val r = route(a, candidate("B") { _, _, _ -> ModelTurn("b") })
        assertEquals("a", use(r)?.content)
        val reviewer = r.pinnedProvider()!!
        full = true
        assertEquals("b", use(r)?.content)
        full = false
        assertTrue(runCatching { reviewer.complete(JSONArray(), JSONArray(), "none") }
            .exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals("b", r.pinnedProvider()!!.complete(JSONArray(), JSONArray(), "none").content)
    }
}
