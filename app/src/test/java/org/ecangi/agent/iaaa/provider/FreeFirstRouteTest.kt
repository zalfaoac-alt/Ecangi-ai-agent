package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeFirstRouteTest {
    private val calls = mutableListOf<String>()
    private val messages = JSONArray()
    private val noTools = JSONArray()
    private fun candidate(name: String, ready: () -> Boolean = { true }, answer: suspend () -> ModelTurn) =
        FreeFirstRoute.Candidate(name, ready, object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls += name
                return answer()
            }
        })
    private fun route(vararg candidates: FreeFirstRoute.Candidate, paid: Boolean = false) =
        FreeFirstRoute({ true }, { paid }, { candidates.toList() }, { "No approved free provider" })
    private suspend fun use(route: FreeFirstRoute) = route.attempt(messages, noTools, "auto")

    @Test fun definitiveQuotaGoesToNextFreeAndPinsSuccessfulProvider() = runBlocking {
        val a = candidate("A") { throw compatibleHttpFailure(429, "{}") }
        val b = candidate("B") { ModelTurn("ok") }
        val r = route(a, b)
        assertEquals("ok", use(r)?.content)
        assertEquals("ok", use(r)?.content)
        assertEquals(listOf("A", "B", "B"), calls)
    }
    @Test fun paidFallbackRequiresExplicitPermission() = runBlocking {
        val q = candidate("A") { throw CompatibleHttpError(429, definiteQuotaRejection = true, dailyQuotaExhausted =
            true) }
        assertTrue(runCatching { use(route(q)) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertNull(use(route(q, paid = true)))
    }
    @Test fun refusesPolicyOrAmbiguousMidstreamQuotaWithoutSwitching() = runBlocking {
        val b = candidate("B") { ModelTurn("bad") }
        val policy = candidate("A") { throw compatibleHttpFailure(403, "{}") }
        assertTrue(runCatching { use(route(policy, b, paid = true)) }.exceptionOrNull() is CompatibleRefusal)
        val partial = candidate("A") { throw CompatibleHttpError(429) }
        assertTrue(runCatching { use(route(partial, b, paid = true)) }.exceptionOrNull() is CompatibleHttpError)
        assertEquals(listOf("A", "A"), calls)
    }

    @Test fun transientRateLimitDoesNotAuthorizePaidFallback() = runBlocking {
        val a = candidate("A") { throw compatibleHttpFailure(429, "{}") }
        val r = route(a, paid = true)
        assertTrue(runCatching { use(r) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(listOf("A"), calls)
    }
    @Test fun emptyOrRevokedPoolNeverSpends() = runBlocking {
        val a = candidate("A", { false }) { ModelTurn("bad") }
        assertTrue(runCatching { use(route(a, paid = true)) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertTrue(runCatching { use(route(paid = true)) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertTrue(calls.isEmpty())
    }
    @Test fun quotaAfterSuccessfulTurnNeverReplaysOnOtherProvider() = runBlocking {
        var first = true
        val a = candidate("A") {
            if (first) { first = false; ModelTurn("ok") } else throw compatibleHttpFailure(429, "{}")
        }
        val b = candidate("B") { ModelTurn("bad") }
        val r = route(a, b, paid = true)
        assertEquals("ok", use(r)?.content)
        assertTrue(runCatching { use(r) }.exceptionOrNull() is CompatibleHttpError)
        assertEquals(listOf("A", "A"), calls)
    }
    @Test fun revocationAndCancellationDoNotFallback() = runBlocking {
        var allowed = true
        val a = candidate("A", { allowed }) { ModelTurn("ok") }
        val b = candidate("B") { ModelTurn("bad") }
        val r = route(a, b, paid = true)
        use(r); allowed = false
        assertTrue(runCatching { use(r) }.exceptionOrNull() is ProviderFailure.Unavailable)
        val c = candidate("C") { throw CancellationException("Stop") }
        assertTrue(runCatching { use(route(c, b, paid = true)) }.exceptionOrNull() is CancellationException)
        assertEquals(listOf("A", "C"), calls)
    }

    /** Owner's decision of 25 December 2026. */
    @Test fun whenEveryFreeServiceIsDownThePaidPrimaryAnswersOnlyWithHisSwitch() = runBlocking {
        for (failure in listOf(CompatibleHttpError(503), ProviderNotDispatched(), java.net.SocketTimeoutException())) {
            val a = candidate("A") { throw failure }
            val used = candidate("B") { throw CompatibleHttpError(429, true, true) }
            assertNull(use(route(a, used, paid = true)))
            assertEquals("told as it is, so it may be tried again", failure,
                runCatching { use(route(a, used)) }.exceptionOrNull())
        }
        val offline = candidate("A") { throw PhoneOffline() }
        assertTrue(runCatching { use(route(offline, paid = true)) }.exceptionOrNull() is PhoneOffline)
    }

    @Test fun aServiceThatGoesDownLaterHandsOverUnlessSomethingWasChanged() = runBlocking {
        suspend fun later(history: JSONArray): Result<ModelTurn?> {
            var first = true
            val r = route(candidate("A") { if (first) { first = false; ModelTurn("ok") } else
                throw CompatibleHttpError(503) }, paid = true)
            use(r)
            return runCatching { r.attempt(history, noTools, "auto") }
        }
        val again = later(messages)
        assertTrue(again.isSuccess && again.getOrNull() == null)
        val changed = JSONArray().put(org.json.JSONObject().put("role", "tool").put("content", "sent"))
        assertTrue(later(changed).exceptionOrNull() is CompatibleHttpError)
    }

    /** The model that reviews an answer is the one that wrote it, and only while it may still be used. */
    @Test fun theReviewerIsAskedOnlyWhileItMayBeUsed() = runBlocking {
        var ready = true
        val r = route(candidate("A", { ready }) { ModelTurn("ok") })
        use(r)
        val reviewer = r.pinnedProvider()!!
        assertEquals("ok", reviewer.complete(messages, noTools, "none").content)
        ready = false
        assertTrue(runCatching { reviewer.complete(messages, noTools, "none") }
            .exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals("nothing is sent to it any more", 2, calls.size)
        // Taken away while it was answering: that answer is not used either.
        ready = true
        val late = route(candidate("B", { ready }) { calls.count { it == "B" }.let { if (it > 1) ready = false }
            ModelTurn("ok") })
        use(late)
        assertTrue(runCatching { late.pinnedProvider()!!.complete(messages, noTools, "none") }
            .exceptionOrNull() is ProviderFailure.Unavailable)
    }
}
