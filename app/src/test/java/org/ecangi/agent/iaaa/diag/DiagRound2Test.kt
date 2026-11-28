package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore.AuditEvent
import org.ecangi.agent.iaaa.execution.ExecutionStore.Step
import org.ecangi.agent.iaaa.execution.ExecutionStore.StepState
import org.ecangi.agent.iaaa.execution.ExecutionStore.Task
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
import org.junit.Test

/** ChatGPT second-round findings R7.2, R7.4, R7.5 — written before the corrections and run against the unchanged code first. */
class DiagRound2Test {
    private val now = 2_000_000_000L
    private fun forget(state: StepState, args: String = """{"key":"k"}""", hash: Boolean = true, approvedAt: Long? = now - 60_000) =
        Step("s1", "forget k", "forget", args, "c", state, verified = state == StepState.DONE,
            approvedAt = approvedAt).let { if (hash) it.copy(approvedHash = ExecutionPolicy.stepHash(it)) else it }
    private fun incidents(vararg t: Task) = IntegrityRules.run(IntegrityRules.Input(t.toList(), emptyList(), emptyList(), now, now)).incidents

    /** R7.2: valid-looking approval but no start evidence for this step → INSUFFICIENT_EVIDENCE, not silence. */
    @Test fun noStartEvidenceIsInsufficientEvidence() {
        val i = incidents(Task("a", "g", "o", State.COMPLETED, listOf(forget(StepState.DONE)))).filter { it.rule == "approval-evidence" }
        assertEquals(1, i.size); assertEquals(Incident.Cause.INSUFFICIENT_EVIDENCE, i[0].cause)
    }

    /** R7.2: an UNCERTAIN event of another step must not excuse this step's missing approval. */
    @Test fun anotherStepsUncertaintyDoesNotExcuseThisOne() {
        val t = Task("a", "g", "o", State.COMPLETED, listOf(forget(StepState.DONE, hash = false, approvedAt = null)),
            audit = listOf(AuditEvent(now - 1000, "UNCERTAIN", "RUNNING", "OUTCOME_UNKNOWN", "other step was cut")))
        val i = incidents(t).filter { it.rule == "approval-evidence" }
        assertEquals(1, i.size); assertEquals(Incident.Cause.CONFIRMED, i[0].cause); assertEquals(Incident.Severity.P1, i[0].severity)
    }

    /** R7.4: a pruned dependency must not hide a violation by another, existing, unproven dependency. */
    @Test fun eachDependencyIsJudgedOnItsOwn() {
        val unproven = Task("p", "g", "o", State.COMPLETED, listOf(Step("x", "t", "open_app", "{}", "c", StepState.EXECUTED)))
        val d = Task("d", "g", "o", State.COMPLETED, listOf(Step("y", "t", "web_search", "{}", "c", StepState.DONE, verified = true)),
            dependsOn = listOf("pruned-long-ago", "p"))
        assertTrue(incidents(unproven, d).any { it.rule == "dependency-violation" })
    }

    /** R7.5: escaped and nested JSON credentials are redacted. */
    @Test fun escapedAndNestedSecretsAreRedacted() {
        val escaped = """{\"error\":\"denied\",\"token\":\"syn-secret-77\"}"""
        val nested = """{"auth":{"password":"a\"b-syn-secret-88","user":"x"}}"""
        assertFalse(Sanitize.text(escaped).contains("syn-secret-77"))
        assertFalse(Sanitize.text(nested).contains("syn-secret-88"))
        assertFalse(Sanitize.text("https://user:syn-pass-99@host.example/x").contains("syn-pass-99"))
    }
}
