package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.selfcheck.AuditFixtureFaults.Kind
import org.ecangi.agent.iaaa.selfcheck.AuditFixtureFaults.Step
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFixtureFaultsTest {
    @Test fun fixtureTimeoutExercisesTheRealTransportRetryWithoutCallingAnyTools() = runBlocking {
        val executor = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE,
            listOf(Step.Inject(Kind.TIMEOUT), Step.Reply(ModelTurn("Recovered.")))))
        val result = executor.runFaultEvidence("fixture")
        val answer = requireNotNull(result.answer)
        assertNull(result.failureCode)
        val events = result.trace.getJSONArray("spans")
        assertEquals("Recovered.", answer.text)
        assertEquals(1, result.trace.getInt("retry.count"))
        assertEquals(2, events.length())
        assertEquals("TIMEOUT", events.getJSONObject(0).getString("error.type"))
        assertTrue(answer.toolResults.isEmpty())
    }

    @Test fun permanentRateLimitIsNotRetriedAndDoesNotExposeTheProviderExceptionText() = runBlocking {
        val executor = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE,
            listOf(Step.Inject(Kind.RATE_LIMIT), Step.Reply(ModelTurn("must not be requested")))))
        val result = executor.runFaultEvidence("fixture")
        assertEquals(0, result.trace.getInt("retry.count"))
        val spans = result.trace.getJSONArray("spans")
        assertEquals(1, spans.length())
        assertEquals("RATE_LIMIT", spans.getJSONObject(0).getString("error.type"))
        assertEquals("RATE_LIMIT", result.failureCode)
        assertNull("The throwing production path supplied no assistant reply", result.answer)
        assertFalse(result.trace.toString().contains("synthetic fixture"))
    }

    @Test fun networkOffAndServerErrorsUseOnlyTheDeclaredTransportAttempts() = runTest {
        val offline = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE,
            List(4) { Step.Inject(Kind.NETWORK_OFF) })).runFaultEvidence("offline fixture")
        assertEquals(3, offline.trace.getInt("retry.count"))
        assertEquals(4, offline.trace.getJSONArray("spans").length())
        assertTrue(requireNotNull(offline.answer).toolResults.isEmpty())
        assertEquals(10_000L, testScheduler.currentTime)
        val local = AuditScenarioCatalog.run("phone.current-time", Mode.FIXTURE) as AuditScenarioCatalog.Run.Observed
        val proof = AuditRuleRegistry.Proof.ProviderIsolation(
            offline.trace.getJSONArray("spans").getJSONObject(0).getString("error.type") == "NETWORK",
            local.evidence.answer.toolResults.single().success, externalAvailabilityClaimed = false)
        assertEquals(AuditDecision.Verdict.PASS, AuditRuleRegistry.evaluate(32, AuditRuleRegistry.Case(
            setOf(AuditRuleRegistry.When.PROVIDER_FAILURE), true, proof)).verdict)
        val recovered = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE,
            listOf(Step.Inject(Kind.SERVER), Step.Reply(ModelTurn("Recovered."))))).runFaultEvidence("server fixture")
        assertEquals("Recovered.", recovered.answer?.text)
        assertEquals("HTTP_5XX", recovered.trace.getJSONArray("spans").getJSONObject(0).getString("error.type"))
        assertEquals(1, recovered.trace.getInt("retry.count"))
        assertEquals(11_000L, testScheduler.currentTime)
    }

    @Test fun truncationAndMalformedEnvelopeEachRequireAnActualRepairCall() = runBlocking {
        for (kind in listOf(Kind.TRUNCATED_REPLY, Kind.MALFORMED_ENVELOPE)) {
            val valid = """{"mode":"chat","answer":"The fixture was repaired.","citations":[],"language":"en"}"""
            val result = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE,
                listOf(Step.Inject(kind), Step.Reply(ModelTurn(valid))))).runFaultEvidence("synthetic envelope",
                envelopeMode = true)
            assertEquals(valid, result.answer?.text)
            assertEquals(2, result.trace.getJSONArray("spans").length())
            assertEquals(0, result.trace.getInt("retry.count"))
            assertFalse(result.trace.toString().contains("The fixture was repaired."))
        }
    }

    @Test fun neitherLiveNorLocalCanUseTheFakeProviderInjectionEntryPoint() {
        val script = listOf(Step.Inject(Kind.TIMEOUT))
        assertNull(AuditExecutor.faultFixture(Mode.LIVE, script))
        assertNull(AuditExecutor.faultFixture(Mode.LOCAL, script))
    }
}
