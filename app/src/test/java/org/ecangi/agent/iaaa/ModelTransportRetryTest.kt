package org.ecangi.agent.iaaa

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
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

    @Test fun cancelledProviderCannotHandALateReplyToTheEngine() = runTest {
        val entered = CompletableDeferred<Unit>()
        var lateReplyAttempted = false
        var reachedEngine = false
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                entered.complete(Unit)
                return try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    lateReplyAttempted = true
                    ModelTurn("Late reply")
                }
            }
        }
        val job = async {
            ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto")
            reachedEngine = true
        }
        entered.await()
        job.cancel()
        job.join()
        assertTrue("control: the provider actually attempted to return a reply", lateReplyAttempted)
        assertFalse("a cancelled result must never reach the engine", reachedEngine)
    }

    @Test fun serverErrorUsesNetworkWaits() {
        assertTrue(ModelTransportRetry.isNetwork(IOException("DeepSeek HTTP 503")))
        assertFalse(ModelTransportRetry.isNetwork(IOException("DeepSeek HTTP 400")))
    }
}
