package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.ExecutionOutcomeGuard
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Test the native action receipt -> actual learning metric boundary, without external effects. */
class LearningReceiptWitnessTest {
    @Test fun partiallyCompletedActionCannotTrainTheToolAsWorked() {
        val receipt = ToolExecutionRecord("partial", "save_to_file", true,
            """{"saved":true,"filename":"synthetic.txt","bytes":5,"readBack":false}""")
        val verdict = ExecutionOutcomeGuard.verdict(receipt)
        assertEquals(StepVerifier.Status.PARTIAL, verdict.status)
        val observed = receipt.copy(actionVerdict = verdict)
        assertNull("Incomplete outcome must not increase the completed-success metric",
            ExperienceObserver.outcome(observed))
        assertTrue(ExperienceObserver.outcomes(listOf(observed)).isEmpty())
    }

    @Test fun realVerifiedAndProvenTechnicalFailureKeepTheirDifferentLearningOutcomes() {
        val verified = ToolExecutionRecord("ok", "remember", true, """{"status":"saved","id":"synthetic"}""")
        val v = ExecutionOutcomeGuard.verdict(verified)
        assertEquals(StepVerifier.Status.VERIFIED, v.status)
        assertEquals(Outcome.WORKED, ExperienceObserver.outcome(verified.copy(actionVerdict = v)))
        val failed = ToolExecutionRecord("fail", "read_web_page", false, "TOOL_FAILED:IOException")
        assertEquals(Outcome.FAILED, ExperienceObserver.outcome(failed))
    }
}
