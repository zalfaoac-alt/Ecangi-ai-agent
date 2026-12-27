package org.ecangi.agent.audit

import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dot's witnesses on 63accf68 for autonomous work (AUT-R01), with Dot's own values. The first was red there. */
class DotAutWitnessTest {
    private fun approved(at: Long): ExecutionStore.Step {
        val raw = ExecutionStore.Step("s", "Synthetic", "forget", """{"fixture":"synthetic only"}""", "none")
        return raw.copy(approvedAt = at, approvedHash = ExecutionPolicy.stepHash(raw))
    }

    private fun task(s: ExecutionStore.Step) = ExecutionStore.Task("t", "fixture", "synthetic",
        TaskMachine.State.QUEUED, listOf(s))

    @Test fun backwardsClockMustNotMakeAnOutwardApprovalIndefinitelyValid() {
        val s = approved(1_000_000L)
        assertTrue("negative elapsed age cannot prove current authorization",
            ExecutionPolicy.needsApproval(task(s), s, now = 1L))
    }

    @Test fun legitimateFreshApprovalWorksAndExpiredApprovalDoesNot() {
        val s = approved(1_000_000L)
        assertFalse(ExecutionPolicy.needsApproval(task(s), s, now = 1_000_001L))
        assertTrue(ExecutionPolicy.needsApproval(task(s), s,
            now = 1_000_000L + ExecutionPolicy.PER_OPERATION_VALID_MS + 1))
    }
}
