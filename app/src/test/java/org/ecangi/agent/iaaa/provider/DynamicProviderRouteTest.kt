package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DynamicProviderRouteTest {
    private val calls = mutableListOf<String>()
    private fun candidate(name: String, paid: Boolean = false, ready: () -> Boolean = { true },
                          fits: (JSONArray, JSONArray, String) -> Boolean = { _, _, _ -> true }, quotaGroup: String = name,
                          answer: suspend (JSONArray, JSONArray, String) -> ModelTurn) =
        FreeFirstRoute.Candidate(name, ready, object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls += name
                return answer(messages, tools, toolChoice)
            }
        }, id = name, paid = paid, dynamic = true, fits = fits, quotaGroup = quotaGroup)

    private fun route(vararg providers: FreeFirstRoute.Candidate) =
        FreeFirstRoute({ true }, { false }, { emptyList() }, { "No approved provider" },
            dynamicCandidates = { providers.toList() })
    private suspend fun use(route: FreeFirstRoute, history: JSONArray = JSONArray(), tools: JSONArray = JSONArray()) =
        route.attempt(history, tools, "auto")

    @Test fun freeBeforePaidAndReturnToFreeOnNextRun() = runBlocking {
        var available = false
        val paid = candidate("paid", paid = true) { _, _, _ -> ModelTurn("paid") }
        val free = candidate("free", ready = { available }) { _, _, _ -> ModelTurn("free") }
        val running = route(paid, free)
        assertEquals("paid", use(running)?.content)
        available = true
        assertEquals("free", use(running)?.content)
        assertEquals("free", use(route(paid, free))?.content)
        assertEquals(listOf("paid", "free", "free"), calls)
    }

    @Test fun definiteRejectionSwitchesToAnotherQualifiedFreeBeforePaid() = runBlocking {
        val first = candidate("first") { _, _, _ -> throw CompatibleHttpError(429, true, true) }
        val second = candidate("second") { _, _, _ -> ModelTurn("ok") }
        val paid = candidate("paid", paid = true) { _, _, _ -> ModelTurn("paid") }
        assertEquals("ok", use(route(paid, first, second))?.content)
        assertEquals(listOf("first", "second"), calls)
    }

    @Test fun exhaustedCredentialQuotaIsNotRetriedThroughAnotherModelOnSameKey() = runBlocking {
        val a = candidate("model-a", quotaGroup = "account-a") { _, _, _ -> throw CompatibleHttpError(429, true, true) }
        val b = candidate("model-b", quotaGroup = "account-a") { _, _, _ -> ModelTurn("wrong") }
        val c = candidate("model-c", quotaGroup = "account-b") { _, _, _ -> ModelTurn("ok") }
        assertEquals("ok", use(route(a, b, c))?.content)
        assertEquals(listOf("model-a", "model-c"), calls)
    }

    @Test fun safePredispatchFailureCanUseAuthorizedPaidButAmbiguousFailureCannot() = runBlocking {
        val first = candidate("first") { _, _, _ -> throw ProviderNotDispatched() }
        val paid = candidate("paid", paid = true) { _, _, _ -> ModelTurn("ok") }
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
        val p = candidate("paid", paid = true) { _, _, _ -> ModelTurn("not allowed") }
        val stopped = candidate("cancelled") { _, _, _ -> throw CancellationException("Stop") }
        assertTrue(runCatching { use(route(stopped, p)) }.exceptionOrNull() is CancellationException)
        val refusal = candidate("refusal") { _, _, _ -> throw CompatibleRefusal() }
        assertTrue(runCatching { use(route(refusal, p)) }.exceptionOrNull() is CompatibleRefusal)
        assertEquals(listOf("cancelled", "refusal"), calls)
    }
}
