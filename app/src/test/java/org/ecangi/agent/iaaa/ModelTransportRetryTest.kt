package org.ecangi.agent.iaaa

import kotlinx.coroutines.async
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
                if (++calls == 1) throw java.net.SocketException("synthetic transport failure")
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
    @Test fun authPermissionAndRequestFailuresNeverConsumeARetry() = runTest {
        for (failure in listOf(DeepSeekKeyMissing(), ProviderErrors.Http(ProviderErrors.Vendor.DEEPSEEK, 401),
            ProviderErrors.Http(ProviderErrors.Vendor.GEMINI, 403), IOException("unrelated text HTTP 503"))) {
            var calls = 0
            val provider = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    calls++
                    throw failure
                }
            }
            val actual = runCatching { ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto") }.exceptionOrNull()!!
            assertEquals(failure.javaClass, actual.javaClass)
            assertEquals(ProviderErrors.classify(failure), ProviderErrors.classify(actual))
            assertEquals(1, calls)
        }
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun mixingTransientKindsStillUsesOneBoundedBudget() = runTest {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (++calls == 1) throw java.net.SocketException("synthetic")
                throw ProviderErrors.Http(ProviderErrors.Vendor.DEEPSEEK, 503)
            }
        }
        assertTrue(runCatching { ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto",
            List(20) { 1L }) }.isFailure)
        assertEquals(4, calls)
        assertEquals(352L, testScheduler.currentTime)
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

    @Test fun serverErrorUsesNetworkWaits() {
        assertTrue(ModelTransportRetry.isNetwork(IOException("DeepSeek HTTP 503")))
        assertFalse(ModelTransportRetry.isNetwork(IOException("DeepSeek HTTP 400")))
    }
}
