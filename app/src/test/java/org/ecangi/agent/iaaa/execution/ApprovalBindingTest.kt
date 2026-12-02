package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrective register F-S02: an approval is good only for exactly what was shown, and only for a while. */
class ApprovalBindingTest {
    private fun task(id: String, tool: String = "dial", args: String = """{"to":"Ahmed"}""", approvedAt: Long? = null, approvedPlan: String = "") =
        ExecutionStore.Task(id, "goal", "owner", TaskMachine.State.WAITING_FOR_APPROVAL,
            listOf(ExecutionStore.Step("s1", "t", tool, args, "check")), approvedAt = approvedAt, approvedPlan = approvedPlan)

    @Test fun anOperationApprovalExpires() {
        val t = task("a")
        val step = t.steps[0].copy(approvedAt = 1_000L, approvedHash = ExecutionPolicy.stepHash(t.steps[0]))
        assertFalse(ExecutionPolicy.needsApproval(t.copy(steps = listOf(step)), step, now = 1_000L + 60_000))
        assertTrue(ExecutionPolicy.needsApproval(t.copy(steps = listOf(step)), step, now = 1_000L + ExecutionPolicy.PER_OPERATION_VALID_MS + 1))
    }

    @Test fun aPlanApprovalExpiresToo() {
        val t = task("a", tool = "remember")  // reversible
        val approved = t.copy(approvedAt = 1_000L, approvedPlan = ExecutionPolicy.planHash(t))
        assertFalse(ExecutionPolicy.needsApproval(approved, approved.steps[0], now = 2_000L))
        assertTrue(ExecutionPolicy.needsApproval(approved, approved.steps[0], now = 1_000L + ExecutionPolicy.PER_OPERATION_VALID_MS + 1))
    }

    @Test fun aPlanApprovalIsBoundToItsTask() {
        assertNotEquals(ExecutionPolicy.planHash(task("a", tool = "remember")), ExecutionPolicy.planHash(task("b", tool = "remember")))
    }

    @Test fun changedArgumentsVoidTheApproval() {
        val base = task("a")
        val step = base.steps[0].copy(approvedAt = 1_000L, approvedHash = ExecutionPolicy.stepHash(base.steps[0]))
        val changed = step.copy(args = """{"to":"Karim"}""")
        assertTrue(ExecutionPolicy.needsApproval(base.copy(steps = listOf(changed)), changed, now = 2_000L))
    }
}
