package org.ecangi.agent.cleanv2

import kotlinx.coroutines.test.runTest
import org.ecangi.agent.iaaa.GeminiBusy
import org.ecangi.agent.iaaa.GeminiKeyMissing
import org.ecangi.agent.iaaa.GeminiModelUnavailable
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException

class GeminiVisionClientTest {
    @Before fun reset() { GeminiVisionClient.preferred = 0 }

    private class Script(private val replies: List<Any>) {
        val models = mutableListOf<String>()
        suspend fun send(model: String, key: String, body: String): Pair<Int, String> {
            models += model
            val reply = replies.getOrElse(models.size - 1) { replies.last() }
            if (reply is Exception) throw reply
            return reply as Pair<Int, String>
        }
    }

    private fun client(script: Script, key: String = "k") =
        GeminiVisionClient({ key }, send = { m, k, b -> script.send(m, k, b) })

    @Test fun busyServiceRetriesThenSucceeds() = runTest {
        val script = Script(listOf(503 to "", 503 to "", 200 to "ok"))
        assertEquals("ok", client(script).generate("{}"))
        assertEquals(listOf("gemini-3.6-flash", "gemini-3.6-flash", "gemini-3.6-flash"), script.models)
        assertEquals(7_000L, testScheduler.currentTime)
    }

    @Test fun busyOrQuotaDoesNotResetTheBudgetOnAnotherModel() = runTest {
        val script = Script(listOf(503 to "", 503 to "", 503 to "", 429 to "", 200 to "ok"))
        val failure = runCatching { client(script).generate("{}") }.exceptionOrNull()!!
        assertEquals(org.ecangi.agent.iaaa.ProviderErrors.Kind.RATE_LIMIT,
            org.ecangi.agent.iaaa.ProviderErrors.classify(failure).kind)
        assertEquals(List(4) { "gemini-3.6-flash" }, script.models)
    }

    @Test fun theSameBudgetHoldsAcrossNetworkFailureAndAnExplicitlyMissingModel() = runTest {
        val script = Script(listOf(UnknownHostException("fixture"), 503 to "", 404 to "", 503 to "", 503 to "", 200 to "ok"))
        assertTrue(runCatching { client(script).generate("{}") }.isFailure)
        assertEquals(listOf("gemini-3.6-flash", "gemini-3.6-flash", "gemini-3.6-flash",
            "gemini-flash-latest", "gemini-flash-latest"), script.models)
    }

    @Test fun modelNotFoundUsesFallbackAndRemembersIt() = runTest {
        val script = Script(listOf(404 to "", 200 to "ok", 200 to "ok"))
        assertEquals("ok", client(script).generate("{}"))
        assertEquals("ok", client(script).generate("{}"))
        assertEquals(listOf("gemini-3.6-flash", "gemini-flash-latest", "gemini-flash-latest"), script.models)
    }

    @Test fun bothModelsMissingIsReportedAsUnavailable() = runTest {
        val script = Script(listOf(404 to ""))
        try { client(script).generate("{}"); fail() } catch (_: GeminiModelUnavailable) {}
    }

    @Test fun bothModelsBusyIsReportedAsBusy() = runTest {
        val script = Script(listOf(503 to ""))
        try { client(script).generate("{}"); fail() } catch (_: GeminiBusy) {}
    }

    @Test fun dnsFailuresRetryThenSucceed() = runTest {
        val script = Script(listOf(UnknownHostException("x"), UnknownHostException("x"), 200 to "ok"))
        assertEquals("ok", client(script).generate("{}"))
        assertEquals(4_000L, testScheduler.currentTime)
    }

    @Test fun missingKeyIsTypedAndSendsNothing() = runTest {
        val script = Script(listOf(200 to "ok"))
        try { client(script, key = " ").generate("{}"); fail() } catch (_: GeminiKeyMissing) {}
        assertTrue(script.models.isEmpty())
    }

    @Test fun rejectedKeyIsNotRetried() = runTest {
        val script = Script(listOf(403 to ""))
        try { client(script).generate("{}"); fail() } catch (e: java.io.IOException) {
            assertEquals("Gemini Vision HTTP 403", e.message)
        }
        assertEquals(1, script.models.size)
    }
}
