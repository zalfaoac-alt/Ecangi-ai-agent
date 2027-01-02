package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.execution.ExecutionStore.AuditEvent
import org.ecangi.agent.iaaa.execution.ExecutionStore.Step
import org.ecangi.agent.iaaa.execution.ExecutionStore.StepState
import org.ecangi.agent.iaaa.execution.ExecutionStore.Task
import org.ecangi.agent.iaaa.execution.GoalStore
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 5A faults 5, 6, 7, 8, 9, 10, 12, 16, 26: one failing and one clean case per rule, and rule isolation. */
class IntegrityRulesTest {
    private val now = 100_000_000L
    private fun step(state: StepState, tool: String = "web_search", verified: Boolean? = null, hash: String = "") =
        Step("s", "t", tool, "{}", "c", state, verified = verified, approvedHash = hash)
    private fun task(id: String, state: State, steps: List<Step> = emptyList(), deps: List<String> = emptyList(),
                     leaseAt: Long? = null, updated: Long = now, audit: List<AuditEvent> = emptyList(),
                     plan: String = "",
                     goal: String = "", version: Int = 1) =
        Task(id, "g", "o", state, steps, leaseAt = leaseAt, updated = updated, audit = audit, approvedPlan = plan,
            dependsOn = deps, goalId = goal, planVersion = version)
    private fun rules(tasks: List<Task>, goals: List<GoalStore.Goal> = emptyList(),
        failures: List<FailureLog.Event> = emptyList(),
                      last: Long? = now) = IntegrityRules.run(
                      IntegrityRules.Input(tasks, goals, failures, now, last)).incidents.map { it.rule }

    @Test fun aCleanStateRaisesNothing() {
        assertEquals(emptyList<String>(), rules(listOf(
            task("a", State.COMPLETED, listOf(step(StepState.DONE, verified = true))),
            task("b", State.QUEUED, listOf(step(StepState.PENDING)), deps = listOf("a")),
            task("c", State.RUNNING, listOf(step(StepState.RUNNING)), leaseAt = now - 60_000),
            // approved plan = the real plan hash (F03)
            task("d", State.COMPLETED, listOf(step(StepState.DONE, "save_to_file", true))).let {
                it.copy(approvedPlan = org.ecangi.agent.iaaa.execution.ExecutionPolicy.planHash(it)) })))
    }

    @Test fun eachRuleFindsItsFault() {
        assertTrue("stale-running" in rules(listOf(task("a", State.RUNNING, listOf(step(StepState.RUNNING)),
            leaseAt = now - 3 * TaskRunner.STALE_LEASE))))
        assertTrue("completed-with-open-steps" in rules(
            listOf(task("a", State.COMPLETED, listOf(step(StepState.PENDING))))))
        assertTrue("done-without-proof" in rules(listOf(
            task("a", State.COMPLETED, listOf(step(StepState.DONE, verified = null))))))
        assertTrue("dependency-violation" in rules(listOf(task("a", State.QUEUED, listOf(step(StepState.PENDING))),
            task("b", State.RUNNING, listOf(step(StepState.RUNNING)), deps = listOf("a"), leaseAt = now))))
        assertTrue("approval-evidence" in rules(listOf(
            task("a", State.COMPLETED, listOf(step(StepState.DONE, "save_to_file", true))))))
        assertTrue("retry-loop" in rules(listOf(task("a", State.RETRYING,
            audit = (1..6).map { AuditEvent(now - it * 1000, "TRANSIENT_ERROR", "RUNNING", "RETRYING", "") }))))
        assertTrue("unknown-outcome-left" in rules(listOf(
            task("a", State.OUTCOME_UNKNOWN, updated = now - 25 * 3_600_000L))))
        assertTrue("goal-record-behind" in rules(listOf(task("a", State.QUEUED, goal = "G", version = 2)),
            listOf(GoalStore.Goal("G", "x", version = 1))))
        assertTrue("repeated-failure" in rules(emptyList(),
            failures = (1..10).map { FailureLog.Event(now - it, FailureLog.Kind.TOOL_FAILURE, "web_search",
            "timeout") }))
        assertTrue("checks-stale" in rules(emptyList(), last = now - 27 * 3_600_000L))
    }

    @Test fun belowTheThresholdsNothingIsRaised() {
        assertFalse("retry-loop" in rules(listOf(task("a", State.RETRYING,
            audit = (1..5).map { AuditEvent(now - it, "TRANSIENT_ERROR", "RUNNING", "RETRYING", "") }))))
        assertFalse("repeated-failure" in rules(emptyList(),
            failures = (1..9).map { FailureLog.Event(now - it, FailureLog.Kind.TOOL_FAILURE, "web_search", "x") }))
        assertFalse("checks-stale" in rules(emptyList(), last = null))   // first run: not stale, just not yet run
    }

    @Test fun aMissingProofIsUnprovenNotFailed() {
        val i = IntegrityRules.run(IntegrityRules.Input(
            listOf(task("a", State.COMPLETED, listOf(step(StepState.EXECUTED)))), emptyList(), emptyList(), now,
            now)).incidents
        assertTrue(i.none { it.rule == "done-without-proof" })   // EXECUTED (said unproven) is honest, not a fault
    }
}
