package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditLocalArithmeticTest {
    @Test fun normalAndCommutedExactGoalsAreIndependentOfTheNativeReceipt() = runBlocking {
        for (commuted in listOf(false, true)) {
            val trial = AuditLocalArithmetic.run(commuted, AuditExecutor.ScenarioBudget(1, 0))
            assertEquals("357", trial.answer.text)
            assertEquals("arithmetic", trial.answer.toolResults.single().name)
            assertEquals(0, trial.answer.modelRounds)
            assertTrue(trial.calibration.isEmpty())
            assertTrue(trial.checks.all { it.verdict == AuditDecision.Verdict.PASS })
        }
    }

    @Test fun globalStopRefusesTheLocalProbeWithoutTemporarilyLiftingStop() = runBlocking {
        val before = ScreenPolicy.stopped.getAndSet(true)
        try {
            val error = runCatching { AuditLocalArithmetic.run(false,
                AuditExecutor.ScenarioBudget(1, 0)) }.exceptionOrNull()
            assertEquals("STOPPED_BY_OWNER", (error as? ProviderFailure.Unavailable)?.text)
            assertTrue(ScreenPolicy.stopped.get())
        } finally { ScreenPolicy.stopped.set(before) }
    }
}
