package org.ecangi.agent.iaaa

import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.ecangi.agent.iaaa.selfcheck.TurnTrace
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import java.net.UnknownHostException
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ModelTransportRetryTest {
    @Test fun transientFailureRetries() = runBlocking {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (++calls == 1) throw IOException("temporary")
                return ModelTurn("ok")
            }
        }
        assertEquals("ok", ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto").content)
        assertEquals(2, calls)
    }

    @Test fun rateLimitDoesNotRetry() = runBlocking {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                throw IOException("HTTP 429")
            }
        }
        try {
            ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto")
            fail("Expected IOException")
        } catch (e: IOException) {
            assertEquals("HTTP 429", e.message)
        }
        assertEquals(1, calls)
    }
    private class Dns(private val failures: Int) : LLMProvider {
        var calls = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            if (++calls <= failures) throw UnknownHostException("api.deepseek.com")
            return ModelTurn("ok")
        }
    }

    @Test fun twoDnsFailuresThenSuccess() = runTest {
        val provider = Dns(2)
        assertEquals("ok", ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto").content)
        assertEquals(3, provider.calls)
        assertEquals(4_000L, testScheduler.currentTime)
    }

    @Test fun fourDnsFailuresGiveUpAfterThreeRetries() = runTest {
        val provider = Dns(10)
        try {
            ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto")
            fail("Expected UnknownHostException")
        } catch (_: UnknownHostException) {
        }
        assertEquals(4, provider.calls)
        assertEquals(10_000L, testScheduler.currentTime)
    }

    @Test fun stopDuringWaitCancelsWithoutAnotherCall() = runTest {
        val provider = Dns(10)
        val job = async { ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto") }
        advanceTimeBy(500)
        job.cancel()
        try { job.await(); fail("Expected cancellation") } catch (_: CancellationException) {}
        assertEquals(1, provider.calls)
    }

    @Test fun onlyActualRetriesShareTheTransportRequestOrdinal() = runTest {
        val trace = TurnTrace("1.2.3", "", 0L)
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val span = checkNotNull(coroutineContext[TraceRuntime]).transport("deepseek", "deepseek-chat")
                val failed = ++calls == 1
                span.finish(null, if (failed) "NETWORK" else null)
                if (failed) throw UnknownHostException("fixture")
                return ModelTurn("ok")
            }
        }
        withContext(TraceRuntime(trace)) {
            repeat(2) { ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto") }
        }
        val spans = trace.finish(null, null, null, null, 0).getJSONArray("spans")
        val observed = (0 until spans.length()).map {
            spans.getJSONObject(it).let { event ->
                event.getLong("transport.request.ordinal") to event.getInt("transport.attempt")
            }
        }
        assertEquals(listOf(1L to 0, 1L to 1, 2L to 0), observed)
    }

    @Test fun serverErrorUsesNetworkWaits() {
        assertTrue(ModelTransportRetry.isNetwork(IOException("DeepSeek HTTP 503")))
        assertFalse(ModelTransportRetry.isNetwork(IOException("DeepSeek HTTP 400")))
    }
}
