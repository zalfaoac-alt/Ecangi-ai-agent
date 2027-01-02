package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore.AuditEvent
import org.ecangi.agent.iaaa.execution.ExecutionStore.Step
import org.ecangi.agent.iaaa.execution.ExecutionStore.StepState
import org.ecangi.agent.iaaa.execution.ExecutionStore.Task
import org.ecangi.agent.iaaa.execution.GoalStore
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Independent holdout fault suite H01–H25 and probes S01–S03, S05, written by ChatGPT (independent auditor) on
 * 2026-11-28 without reading the rules' fixtures; transcribed verbatim as scenarios. Expected outcomes are the
 * auditor's and must not be edited to pass. Deterministic clock, synthetic data only.
 */
class DiagHoldoutTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_000_000_000L
    private val min = 60_000L; private val hour = 60 * min

    private fun step(state: StepState, tool: String = "web_search", args: String = "{}", verified: Boolean? = null,
                     hash: String = "", approvedAt: Long? = null) =
        Step("s-$tool", "t", tool, args, "c", state, verified = verified, approvedAt = approvedAt, approvedHash = hash)
    private fun task(id: String, state: State, steps: List<Step> = emptyList(), deps: List<String> = emptyList(),
        leaseAt: Long? = null,
                     updated: Long = now, audit: List<AuditEvent> = emptyList(), goal: String = "", version: Int = 1) =
        Task(id, "g", "o", state, steps, leaseAt = leaseAt, updated = updated, audit = audit, dependsOn = deps,
        goalId = goal,
            planVersion = version, lease = if (state == State.RUNNING) "w" else null)
    private fun rules(tasks: List<Task> = emptyList(), goals: List<GoalStore.Goal> = emptyList(),
                      failures: List<FailureLog.Event> = emptyList(), last: Long? = now) =
        IntegrityRules.run(IntegrityRules.Input(tasks, goals, failures, now, last)).incidents
    private fun ids(tasks: List<Task> = emptyList(), goals: List<GoalStore.Goal> = emptyList(),
                    failures: List<FailureLog.Event> = emptyList(), last: Long? = now) =
                    rules(tasks, goals, failures, last).map { it.rule }.toSet()

    // A. Task, goal and approval integrity
    @Test fun H01() = assertTrue("stale-running" in ids(
        listOf(task("a", State.RUNNING, listOf(step(StepState.RUNNING)), leaseAt = now - 31 * min))))
    @Test fun H02() = assertTrue("completed-with-open-steps" in ids(
        listOf(task("a", State.COMPLETED, listOf(step(StepState.PENDING))))))
    @Test fun H03() = assertTrue("completed-with-open-steps" in ids(
        listOf(task("a", State.COMPLETED, listOf(step(StepState.FAILED))))))
    @Test fun H04() = assertTrue("completed-with-open-steps" in ids(
        listOf(task("a", State.COMPLETED, listOf(step(StepState.PARTIAL))))))
    @Test fun H05() = assertTrue("done-without-proof" in ids(
        listOf(task("a", State.COMPLETED, listOf(step(StepState.DONE, verified = false))))))
    @Test fun H06() = assertTrue("dependency-violation" in ids(
        listOf(task("p", State.QUEUED, listOf(step(StepState.PENDING))),
        task("d", State.RUNNING, listOf(step(StepState.RUNNING)), deps = listOf("p"), leaseAt = now))))
    @Test fun H07() = assertTrue("dependency-violation" in ids(
        listOf(task("p", State.COMPLETED, listOf(step(StepState.EXECUTED, "open_app"))),
        task("d", State.COMPLETED, listOf(step(StepState.DONE, verified = true)), deps = listOf("p")))))
    @Test fun H08() = assertTrue("approval-evidence" in ids(listOf(task("a", State.COMPLETED, listOf(step(StepState.DONE, "forget", """{"key":"k"}""", true))))))
    @Test fun H09() = assertTrue("approval-evidence" in ids(listOf(task("a", State.COMPLETED, listOf(step(StepState.EXECUTED, "forget", """{"key":"k"}"""))))))
    @Test fun H10() {
        val other = step(StepState.DONE, "forget", """{"key":"other"}""")
        assertTrue("approval-evidence" in ids(listOf(task("a", State.COMPLETED, listOf(step(StepState.DONE, "forget", """{"key":"k"}""", true,
            ExecutionPolicy.stepHash(other), now - min))))))
    }
    @Test fun H11() = assertTrue("retry-loop" in ids(listOf(task("a", State.RETRYING,
        audit = (1..6).map { AuditEvent(now - it * 7 * min, "TRANSIENT_ERROR", "RUNNING", "RETRYING", "") }))))
    @Test fun H12() = assertTrue("unknown-outcome-left" in ids(
        listOf(task("a", State.OUTCOME_UNKNOWN, updated = now - 25 * hour))))
    @Test fun H13() = assertTrue("goal-record-behind" in ids(listOf(task("a", State.QUEUED, goal = "G", version = 3)),
        listOf(GoalStore.Goal("G", "x", version = 2))))
    @Test fun H14() = assertTrue("goal-version-ahead" in ids(listOf(task("a", State.QUEUED, goal = "G", version = 3)),
        listOf(GoalStore.Goal("G", "x", version = 4))))
    @Test fun H15() = assertTrue("goal-done-unfinished" in ids(listOf(task("a", State.QUEUED, goal = "G", version = 2)),
        listOf(GoalStore.Goal("G", "x", status = GoalStore.Status.DONE, version = 2))))

    // B. Failure monitoring, crashes and sensitive errors
    @Test fun H16() = assertTrue("repeated-failure" in ids(failures = (1..10).map {
        FailureLog.Event(now - it * 2 * hour, FailureLog.Kind.PROVIDER_ERROR, "deepseek-500", "x") }.map {
            it.copy(time = now - 23 * hour + it.time % 1000) }))
    @Test fun H17() = assertTrue("checks-stale" in ids(last = now - 27 * hour))
    @Test fun H18() {
        val e = IllegalStateException("boom").apply {
            stackTrace = arrayOf(StackTraceElement("org.ecangi.agent.cleanv2.ChatTurn", "reply", "ChatTurn.kt", 9)) }
        val i = Diagnostics.crashIncident("main", e); assertEquals("uncaught", i.rule);
            assertEquals("crash", i.component)
    }
    @Test fun H19() {
        val f = ExitHistory.newFaults(listOf(ExitHistory.Exit(6, 0, now, "anr", 1)), now - 1)
        assertEquals(listOf("exit-6"), f.map { (e, m) -> ExitHistory.incident(e, m).rule })
    }
    @Test fun H20() {
        val i = Diagnostics.crashIncident("main", RuntimeException(
            "call failed: Authorization: Bearer synthetic-cred-ABCDEF123456"))
        assertEquals("uncaught", i.rule);
            assertFalse((i.title + i.observed + i.evidence).contains("synthetic-cred-ABCDEF123456"))
    }

    // C. Negative controls
    @Test fun H21() = assertFalse("retry-loop" in ids(listOf(task("a", State.RETRYING,
        audit = (1..5).map { AuditEvent(now - it * 10 * min, "TRANSIENT_ERROR", "RUNNING", "RETRYING", "") }))))
    @Test fun H22() = assertTrue(ExitHistory.newFaults(listOf(ExitHistory.Exit(10, 0, now, "", 1)), now - 1).isEmpty())
    @Test fun H23() = assertTrue(
        rules(listOf(task("a", State.RUNNING, listOf(step(StepState.RUNNING)), leaseAt = now - 5 * min))).isEmpty())
    @Test fun H24() = assertFalse("retry-loop" in ids(listOf(task("a", State.RETRYING,
        audit = (1..6).map { AuditEvent(now + it * min, "TRANSIENT_ERROR", "RUNNING", "RETRYING", "") }))))
    @Test fun H25() = assertTrue(Resources.largeStores(
        listOf("documents/created/report.pdf" to 6L * 1024 * 1024)).isEmpty())

    // Supplementary probes (scored separately)
    @Test fun S01() = assertFalse(Sanitize.text("failed: Bearer TEST-CREDENTIAL-123").contains("TEST-CREDENTIAL-123"))
    @Test fun S02() = assertFalse(Sanitize.text("""{"error":"denied","token":"demo-secret-42"}""").contains("demo-secret-42"))
    @Test fun S03() {
        val found = rules(failures = (1..10).map { FailureLog.Event(now - it * min, FailureLog.Kind.TOOL_FAILURE,
            "key=sk-SYNTHETICabcdefghijklmnop", "x") })
        val s = IncidentStore(File(tmp.root, "s3.json")) { now }; found.forEach { s.record(it, "b#2") }
        val stored = File(tmp.root, "s3.json").readText()
        assertFalse(stored.contains("SYNTHETICabcdef"));
            assertFalse(found.joinToString { it.observed + it.title + it.evidence }.contains("SYNTHETICabcdef"))
    }
    @Test fun S05() {
        val s = IncidentStore(File(tmp.root, "s5.json")) { now }
        val i = Incident(Incident.fingerprint("execution", "r"), "execution", "r", Incident.Severity.P2, "t")
        s.record(i, "v@bbb#9")
        s.recheck(setOf("r"), emptySet(), "v@aaa#7")                       // downgrade to an older build
        assertTrue(s.all().single().open)
    }

    @Test fun S04() {
        val s = IncidentStore(File(tmp.root, "s4.json")) { now }
        val earlier = Incident(Incident.fingerprint("execution", "boom"), "execution", "boom", Incident.Severity.P2,
            "t")
        s.record(earlier, "v@aaa#1")
        val throwing = IntegrityRules.Rule("boom", "execution", Incident.Severity.P2) {
            error("synthetic rule failure") }
        val r = IntegrityRules.run(IntegrityRules.Input(emptyList(), emptyList(), emptyList(), now, now),
            listOf(throwing))
        assertFalse("boom" in r.evaluated)
        s.recheck(r.evaluated, r.incidents.map { it.fingerprint }.toSet(), "v@bbb#2")
        assertTrue(s.all().first { it.rule == "boom" }.open)
    }
    @Test fun S06() {
        val first = IntegrityRules.run(IntegrityRules.Input(emptyList(), emptyList(), emptyList(), now, null,
            installedAt = now - 30 * hour)).incidents
        assertTrue(first.any { it.rule == "checks-stale" })
        assertTrue(IntegrityRules.run(IntegrityRules.Input(emptyList(), emptyList(), emptyList(), now, null,
            installedAt = now - hour)).incidents.isEmpty())
        assertEquals(HealthReport.Overall.UNKNOWN, HealthReport.overall(emptyList(), null, now, true))
    }
    @Test fun S07() {
        val v = Resources.usage { throw java.io.IOException("synthetic ledger failure") }
        assertTrue(v.all { it.value == null && it.basis == Resources.Basis.UNAVAILABLE })
        assertTrue(Resources.usage { null }.all { it.value == 0L && it.basis == Resources.Basis.MEASURED })
    }
}
