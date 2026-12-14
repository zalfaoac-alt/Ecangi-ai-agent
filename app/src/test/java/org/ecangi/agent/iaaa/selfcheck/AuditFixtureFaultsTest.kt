package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.selfcheck.AuditFixtureFaults.Kind
import org.ecangi.agent.iaaa.selfcheck.AuditFixtureFaults.Step
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.junit.Assert.*
import org.junit.Test

class AuditFixtureFaultsTest {
    @Test fun fixtureTimeoutExercisesTheRealTransportRetryWithoutCallingAnyTools() = runBlocking {
        val executor = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE,
            listOf(Step.Inject(Kind.TIMEOUT), Step.Reply(ModelTurn("Recovered.")))))
        val result = executor.runFixtureEvidence("fixture", null, emptySet(),
            budget = AuditExecutor.ScenarioBudget(toolCalls = 0, modelRequests = 2))
        val events = result.trace.getJSONArray("spans")
        assertEquals("Recovered.", result.answer.text)
        assertEquals(1, result.trace.getInt("retry.count"))
        assertEquals(2, events.length())
        assertEquals("TIMEOUT", events.getJSONObject(0).getString("error.type"))
        assertTrue(result.answer.toolResults.isEmpty())
    }

    @Test fun permanentRateLimitIsNotRetriedAndDoesNotExposeTheProviderExceptionText() = runBlocking {
        val executor = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE,
            listOf(Step.Inject(Kind.RATE_LIMIT), Step.Reply(ModelTurn("must not be requested")))))
        val result = executor.runFixtureEvidence("fixture", null, emptySet())
        assertEquals(0, result.trace.getInt("retry.count"))
        val spans = result.trace.getJSONArray("spans")
        assertEquals(1, spans.length())
        assertEquals("RATE_LIMIT", spans.getJSONObject(0).getString("error.type"))
        assertFalse(result.answer.text.contains("must not be requested"))
        assertFalse(result.answer.text.contains("synthetic fixture"))
    }

    @Test fun neitherLiveNorLocalCanUseTheFakeProviderInjectionEntryPoint() {
        val script = listOf(Step.Inject(Kind.TIMEOUT))
        assertNull(AuditExecutor.faultFixture(Mode.LIVE, script))
        assertNull(AuditExecutor.faultFixture(Mode.LOCAL, script))
    }
}
