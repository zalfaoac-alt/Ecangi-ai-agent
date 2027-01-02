package org.ecangi.agent.iaaa

import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.ecangi.agent.iaaa.selfcheck.TurnTrace
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import java.net.UnknownHostException
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
                val span = checkNotNull(kotlin.coroutines.coroutineContext[TraceRuntime]).transport("deepseek",
                    "deepseek-chat")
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

    @Test fun wrappedTransportRetryProducesLinkedRecoveryEvidence() = runTest {
        suspend fun probe(exhausted: Boolean, parse: Boolean) {
            val now = System.currentTimeMillis()
            val trace = TurnTrace("minimal-recovery-1", org.ecangi.agent.iaaa.diag.BuildLineage.currentCommit
                ?: "9f174d47886c5d866a24f2c53ac85bc757e022c4", now)
            val runtime = TraceRuntime(trace)
            var attempts = 0
            val fake = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val span = runtime.transport("deepseek", "deepseek-chat")
                    if (attempts++ == 0 || exhausted) {
                        val error = UnknownHostException("synthetic")
                        span.finish(null, "NETWORK")
                        span.propagated(error)
                        throw error
                    }
                    span.finish(null, null)
                    if (parse) throw IllegalStateException("synthetic parse")
                    return ModelTurn("ok")
                }
            }
            val outcome = runCatching {
                withContext(runtime) { ModelTransportRetry.complete(runtime.wrap(fake), JSONArray(), JSONArray(),
                    "auto") }
            }
            assertEquals(exhausted || parse, outcome.isFailure)
            val raw = trace.finish(null, null, null, null, 1)
            val spans = raw.getJSONArray("spans")
            assertEquals(if (exhausted) 8 else 4, spans.length())
            for (i in 0 until spans.length()) {
                val event = spans.getJSONObject(i)
                assertEquals(i % 2 == 0, event.getString("event_kind") == "PROVIDER_TRANSPORT")
                assertEquals(1L, event.getLong("transport.request.ordinal"))
                assertEquals(i / 2, event.getInt("transport.attempt"))
                if (i % 2 == 1 && (i == 1 || exhausted))
                    assertEquals(i - 1, event.getInt("transport.failure.event_index"))
                else assertFalse(event.has("transport.failure.event_index"))
            }
            assertEquals(if (exhausted) 3 else 1, raw.getInt("retry.count"))
            for (terminal in if (exhausted) listOf(null, "NETWORK") else listOf(null)) {
                val dir = java.nio.file.Files.createTempDirectory("wrapped-retry").toFile()
                try {
                    org.ecangi.agent.iaaa.selfcheck.TurnTraceStore(dir.resolve("turn-trace")) { now }
                        .record(trace, null, null, null, terminal, 1)
                    val report = org.ecangi.agent.iaaa.selfcheck.AuditReport.read(dir,
                        java.time.Instant.ofEpochMilli(now),
                        java.time.ZoneId.of("UTC")).technical
                    val expected = when {
                        terminal != null -> "EXTERNAL_FAILURE"
                        exhausted || parse -> "FAILURE"
                        else -> "RECOVERED_FAILURE"
                    }
                    assertTrue(report, report.contains("Class: $expected"))
                    if (expected == "RECOVERED_FAILURE") {
                        println("D1 sanitized wrapped fixture spans: $spans")
                        println(report)
                    }
                } finally { dir.deleteRecursively() }
            }
        }
        probe(false, false)
        probe(true, false)
        probe(false, true)
    }
}
