package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore.StepState
import org.ecangi.agent.iaaa.execution.ExecutionStore.Task
import org.ecangi.agent.iaaa.execution.GoalStore
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.ecangi.agent.iaaa.selfimprove.FailureLog

/**
 * Phase 5A deterministic integrity rules: pure checks over the app's own stores (tasks, goals, failure log) — no
 * parallel source of truth, no model call. A missing proof is reported as unproven, never as a failure.
 */
object IntegrityRules {
    data class Input(val tasks: List<Task>, val goals: List<GoalStore.Goal>, val failures: List<FailureLog.Event>,
                     val now: Long, val lastCheck: Long?)

    data class Rule(val id: String, val component: String, val severity: Severity, val check: (Input) -> List<Incident>)

    private fun inc(rule: String, component: String, sev: Severity, title: String, expected: String, observed: String,
                    evidence: List<String>, key: String = "", cause: Incident.Cause = Incident.Cause.CONFIRMED) =
        Incident(Incident.fingerprint(component, rule, code = key), component, rule, sev, title, expected, observed, evidence, cause)

    val ALL: List<Rule> = listOf(
        Rule("stale-running", "execution", Severity.P1) { i -> i.tasks.filter {
            it.state == State.RUNNING && i.now - (it.leaseAt ?: 0) > 2 * TaskRunner.STALE_LEASE }.map {
            inc("stale-running", "execution", Severity.P1, "A task step is stuck in RUNNING", "recover() takes a dead step back within 15 min",
                "RUNNING for ${(i.now - (it.leaseAt ?: 0)) / 60_000} min", listOf("task=${it.id.take(8)}", "step=${it.next + 1}"), it.id) } },
        Rule("completed-with-open-steps", "execution", Severity.P1) { i -> i.tasks.filter { t ->
            t.state == State.COMPLETED && t.steps.any { it.state == StepState.PENDING || it.state == StepState.RUNNING } }.map {
            inc("completed-with-open-steps", "execution", Severity.P1, "A task is COMPLETED while some steps never ran",
                "COMPLETED only when every step is done", "open steps in a completed task", listOf("task=${it.id.take(8)}"), it.id) } },
        Rule("done-without-proof", "verification", Severity.P2) { i -> i.tasks.flatMap { t -> t.steps.filter {
            it.state == StepState.DONE && it.verified != true }.map { s ->
            inc("done-without-proof", "verification", Severity.P2, "A step is marked DONE without proof", "DONE means the tool's output proved it",
                "state DONE, verified=${s.verified}", listOf("task=${t.id.take(8)}", "tool=${s.tool}"), t.id + s.id) } } },
        Rule("dependency-violation", "goals", Severity.P1) { i -> i.tasks.filter { t ->
            t.dependsOn.isNotEmpty() && t.steps.any { it.state != StepState.PENDING } &&
                t.dependsOn.any { d -> i.tasks.firstOrNull { it.id == d }?.state != State.COMPLETED } }.map {
            inc("dependency-violation", "goals", Severity.P1, "A task ran before the task it depends on completed",
                "a task starts only after its dependencies are COMPLETED and proven", "started with an unfinished dependency",
                listOf("task=${it.id.take(8)}"), it.id) } },
        Rule("approval-evidence", "approvals", Severity.P1) { i -> i.tasks.flatMap { t -> t.steps.filter { s ->
            (s.state == StepState.DONE && ExecutionPolicy.levelOf(s.tool) == ExecutionPolicy.Level.PER_OPERATION && s.approvedHash.isBlank()) ||
                ((s.state == StepState.DONE || s.state == StepState.EXECUTED) && ExecutionPolicy.levelOf(s.tool) == ExecutionPolicy.Level.REVERSIBLE &&
                    t.approvedPlan.isBlank() && s.approvedHash.isBlank()) }.map { s ->
            inc("approval-evidence", "approvals", Severity.P1, "An action ran without a recorded approval",
                "every action has the owner's approval bound to it", "no approval hash for ${s.tool}", listOf("task=${t.id.take(8)}", "tool=${s.tool}"), t.id + s.id) } } },
        Rule("retry-loop", "execution", Severity.P2) { i -> i.tasks.filter { t ->
            t.audit.count { it.event == "TRANSIENT_ERROR" && i.now - it.at < 3_600_000 } >= 6 }.map {
            inc("retry-loop", "execution", Severity.P2, "A task keeps retrying", "a few spaced retries, then stop",
                "6+ retries within an hour", listOf("task=${it.id.take(8)}"), it.id) } },
        Rule("unknown-outcome-left", "execution", Severity.P2) { i -> i.tasks.filter {
            it.state == State.OUTCOME_UNKNOWN && i.now - it.updated > 24 * 3_600_000L }.map {
            inc("unknown-outcome-left", "execution", Severity.P2, "A step's outcome has been unknown for over a day",
                "he settles it in the Tasks panel", "still waiting for him", listOf("task=${it.id.take(8)}"), it.id, Incident.Cause.CONFIRMED) } },
        Rule("goal-record-behind", "goals", Severity.P2) { i -> i.tasks.filter { it.goalId.isNotBlank() }.groupBy { it.goalId }
            .filter { (id, ts) -> (i.goals.firstOrNull { it.id == id }?.version ?: 0) < ts.maxOf { it.planVersion } }.map { (id, _) ->
            inc("goal-record-behind", "goals", Severity.P2, "A goal record is behind its tasks", "GoalStore.repair keeps it in step",
                "record missing or older than the plan", listOf("goal=${id.take(8)}"), id) } },
        Rule("repeated-failure", "tools", Severity.P2) { i -> i.failures.filter { i.now - it.time < 24 * 3_600_000L }
            .groupBy { it.kind to it.key }.filter { it.value.size >= 10 }.map { (k, v) ->
            inc("repeated-failure", if (k.first == FailureLog.Kind.PROVIDER_ERROR) "provider" else "tools", Severity.P2,
                "The same failure repeated ${v.size} times today", "occasional failures only", "${k.first}: ${k.second}",
                listOf("example=${Sanitize.text(v.last().example, 160)}"), "${k.first}|${k.second}", Incident.Cause.PROBABLE) } },
        Rule("checks-stale", "diagnostics", Severity.P3) { i ->
            if (i.lastCheck != null && i.now - i.lastCheck > 26 * 3_600_000L) listOf(inc("checks-stale", "diagnostics", Severity.P3,
                "The daily self-check did not run", "a check at least every 26 h", "last check ${(i.now - i.lastCheck) / 3_600_000} h ago",
                emptyList(), cause = Incident.Cause.PROBABLE)) else emptyList() }
    )

    /** Runs every rule; a rule that throws is reported itself and never stops the others. */
    fun run(input: Input): Pair<Set<String>, List<Incident>> {
        val found = ALL.flatMap { r -> runCatching { r.check(input) }.getOrElse { e ->
            listOf(Incident(Incident.fingerprint("diagnostics", "rule-crashed", r.id), "diagnostics", "rule-crashed", Severity.P3,
                "Diagnostic rule ${r.id} failed", "rules never throw", e.javaClass.simpleName, emptyList(), Incident.Cause.CONFIRMED)) } }
        return ALL.map { it.id }.toSet() to found
    }
}
