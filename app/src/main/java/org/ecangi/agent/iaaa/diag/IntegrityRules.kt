package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore.Step
import org.ecangi.agent.iaaa.execution.ExecutionStore.StepState
import org.ecangi.agent.iaaa.execution.ExecutionStore.Task
import org.ecangi.agent.iaaa.execution.GoalStore
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskOrder
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.ecangi.agent.iaaa.selfimprove.FailureLog

/**
 * Phase 5A deterministic integrity rules over the app's own stores — no parallel source of truth, no model call.
 * Completion, dependency and approval checks reuse the execution engine's own definitions (StepVerifier.allDone,
 * TaskOrder.ready, ExecutionPolicy hashes and validity) so diagnostics can never hold a weaker definition (audit
 * F01–F03).
 * A missing proof is "unproven", and evidence cleared by design is "insufficient evidence", never a confirmed
 * violation.
 */
object IntegrityRules {
    data class Input(val tasks: List<Task>, val goals: List<GoalStore.Goal>, val failures: List<FailureLog.Event>,
                     val now: Long, val lastCheck: Long?, val installedAt: Long? = null)

    data class Rule(val id: String, val component: String, val severity: Severity, val check: (Input) -> List<Incident>)

    /** [evaluated] = rules that ran to the end (a rule that threw was NOT evaluated and can prove nothing — F08). */
    data class Result(val evaluated: Set<String>, val incidents: List<Incident>)

    const val HOUR = 3_600_000L
    /** Inside (now − window, now]: future or rolled-back timestamps never count (audit F05). */
    fun within(at: Long, now: Long, window: Long) = now - at in 0 until window

    private fun inc(rule: String, component: String, sev: Severity, title: String, expected: String, observed: String,
                    evidence: List<String>, key: String = "", cause: Incident.Cause = Incident.Cause.CONFIRMED, subject: String = "") =
        Incident(Incident.fingerprint(component, rule, code = key), component, rule, sev, title, expected, observed, evidence, cause, subject = subject)

    private val RAN = setOf(StepState.DONE, StepState.EXECUTED, StepState.PARTIAL)

    /** Approval evidence for one step that ran, judged by the same rules the engine applied (F03). */
    fun approvalProblem(t: Task, s: Step): Pair<String, Severity>? {
        if (s.state !in RAN) return null
        return when (ExecutionPolicy.levelOf(s.tool)) {
            ExecutionPolicy.Level.PER_OPERATION -> when {
                // R7.2: only THIS step's own owner confirmation (after an interrupted run cleared its approval)
                // excuses a blank hash.
                s.approvedHash.isBlank() && s.ownerConfirmed -> "insufficient" to Severity.P4
                s.approvedHash.isBlank() -> "missing" to Severity.P1
                s.approvedHash != ExecutionPolicy.stepHash(s) -> "mismatch" to Severity.P0
                s.approvedAt == null -> "missing" to Severity.P1
                s.startedAt == null -> "insufficient" to Severity.P4            // no start time for this step: cannot judge validity
                s.approvedAt > s.startedAt -> "approved-after-start" to Severity.P0
                s.startedAt - s.approvedAt > ExecutionPolicy.PER_OPERATION_VALID_MS -> "expired" to Severity.P1
                else -> null
            }
            ExecutionPolicy.Level.REVERSIBLE -> when {
                t.approvedPlan.isBlank() -> "missing-plan" to Severity.P1
                t.approvedPlan != ExecutionPolicy.planHash(t) -> "plan-mismatch" to Severity.P0
                else -> null
            }
            else -> null
        }
    }

    val ALL: List<Rule> = listOf(
        Rule("stale-running", "execution", Severity.P1) { i -> i.tasks.filter {
            it.state == State.RUNNING && i.now - (it.leaseAt ?: 0) > 2 * TaskRunner.STALE_LEASE }.map {
            inc("stale-running", "execution", Severity.P1, "A task step is stuck in RUNNING", "recover() takes a dead step back within 15 min",
                "RUNNING for ${(i.now - (it.leaseAt ?: 0)) / 60_000} min", listOf("task=${it.id.take(8)}", "step=${it.next + 1}"), it.id, subject = it.id) } },
        Rule("completed-with-open-steps", "execution", Severity.P1) { i -> i.tasks.filter { it.state == State.COMPLETED && !StepVerifier.allDone(it) }.map { t ->
            inc("completed-with-open-steps", "execution", Severity.P1, "A task is COMPLETED although not every step is done",
                "COMPLETED only when every step is DONE or EXECUTED (StepVerifier.allDone)",
                "step states: " + t.steps.map { it.state }.filter { it != StepState.DONE && it != StepState.EXECUTED }.distinct().joinToString(),
                listOf("task=${t.id.take(8)}"), t.id, subject = t.id) } },
        Rule("done-without-proof", "verification", Severity.P2) { i -> i.tasks.flatMap { t -> t.steps.filter {
            it.state == StepState.DONE && it.verified != true }.map { s ->
            inc("done-without-proof", "verification", Severity.P2, "A step is marked DONE without proof", "DONE means the tool's output proved it",
                "state DONE, verified=${s.verified}", listOf("task=${t.id.take(8)}", "tool=${s.tool}"), t.id + s.id, subject = t.id) } } },
        Rule("dependency-violation", "goals", Severity.P1) { i -> i.tasks.filter { t ->
            val started = t.state == State.RUNNING || t.state == State.VERIFYING || t.state == State.COMPLETED || t.steps.any { it.state != StepState.PENDING }
            // R7.4: each dependency on its own; a pruned one is missing evidence and never hides a violation by
            // another.
            started && t.dependsOn.filter { d -> i.tasks.any { it.id == d } }.any { d -> !TaskOrder.ready(t.copy(dependsOn = listOf(d)), i.tasks) } }.map {
            inc("dependency-violation", "goals", Severity.P1, "A task ran before the task it depends on was completed and proven",
                "a task starts only when its dependencies are COMPLETED and proven or confirmed by him (TaskOrder.ready)",
                "started with an unfinished or unproven dependency", listOf("task=${it.id.take(8)}"), it.id, subject = it.id) } },
        Rule("approval-evidence", "approvals", Severity.P1) { i -> i.tasks.flatMap { t -> t.steps.mapNotNull { s ->
            approvalProblem(t, s)?.let { (kind, sev) ->
                inc("approval-evidence", "approvals", sev, "An action's approval evidence is $kind",
                    "every action ran under his approval of exactly that operation or plan, while it was valid", "$kind for ${s.tool}",
                    listOf("task=${t.id.take(8)}", "tool=${s.tool}", "state=${s.state}"), t.id + s.id + kind,
                    if (kind == "insufficient") Incident.Cause.INSUFFICIENT_EVIDENCE else Incident.Cause.CONFIRMED, t.id) } } } },
        Rule("retry-loop", "execution", Severity.P2) { i -> i.tasks.filter { t ->
            t.audit.count { it.event == "TRANSIENT_ERROR" && within(it.at, i.now, HOUR) } >= 6 }.map {
            inc("retry-loop", "execution", Severity.P2, "A task keeps retrying", "a few spaced retries, then stop",
                "6+ retries within an hour", listOf("task=${it.id.take(8)}"), it.id, subject = it.id) } },
        Rule("unknown-outcome-left", "execution", Severity.P2) { i -> i.tasks.filter {
            it.state == State.OUTCOME_UNKNOWN && i.now - it.updated > 24 * HOUR }.map {
            inc("unknown-outcome-left", "execution", Severity.P2, "A step's outcome has been unknown for over a day",
                "he settles it in the Tasks panel", "still waiting for him", listOf("task=${it.id.take(8)}"), it.id, subject = it.id) } },
        Rule("goal-record-behind", "goals", Severity.P2) { i -> i.tasks.filter { it.goalId.isNotBlank() }.groupBy { it.goalId }
            .filter { (id, ts) -> (i.goals.firstOrNull { it.id == id }?.version ?: 0) < ts.maxOf { it.planVersion } }.map { (id, _) ->
            inc("goal-record-behind", "goals", Severity.P2, "A goal record is behind its tasks", "GoalStore.repair keeps it in step",
                "record missing or older than the plan", listOf("goal=${id.take(8)}"), id, subject = id) } },
        // F04: the other direction — a goal ahead of every plan it has, or DONE with its current plan unfinished.
        Rule("goal-version-ahead", "goals", Severity.P2) { i -> i.goals.mapNotNull { g ->
            val versions = i.tasks.filter { it.goalId == g.id }.map { it.planVersion }
            if (versions.isEmpty() || versions.max() >= g.version) null   // no tasks left = archived, not inconsistent
            else inc("goal-version-ahead", "goals", Severity.P2, "A goal names a plan version that has no tasks",
                "the goal's current plan version exists in the task store", "goal v${g.version}, newest tasks v${versions.max()}",
                listOf("goal=${g.id.take(8)}"), g.id, subject = g.id) } },
        Rule("goal-done-unfinished", "goals", Severity.P1) { i -> i.goals.filter { g -> g.status == GoalStore.Status.DONE &&
            i.tasks.any { it.goalId == g.id && it.planVersion == g.version && it.state != State.COMPLETED } }.map { g ->
            inc("goal-done-unfinished", "goals", Severity.P1, "A goal is DONE while its current plan is unfinished",
                "DONE only after every task of the current plan is COMPLETED (and he confirmed it)", "unfinished tasks in plan v${g.version}",
                listOf("goal=${g.id.take(8)}"), g.id, subject = g.id) } },
        Rule("repeated-failure", "tools", Severity.P2) { i -> i.failures.filter { within(it.time, i.now, 24 * HOUR) }
            .groupBy { it.kind to it.key }.filter { it.value.size >= 10 }.map { (k, v) ->
            inc("repeated-failure", if (k.first == FailureLog.Kind.PROVIDER_ERROR) "provider" else "tools", Severity.P2,
                "The same failure repeated ${v.size} times today", "occasional failures only", "${k.first}: ${Sanitize.text(k.second, 80)}",
                listOf("example=${Sanitize.text(v.last().example, 160)}"), "${k.first}|${k.second}", Incident.Cause.PROBABLE) } },
        Rule("checks-stale", "diagnostics", Severity.P3) { i -> when {
            i.lastCheck != null && i.now - i.lastCheck > 26 * HOUR -> listOf(inc("checks-stale", "diagnostics", Severity.P3,
                "The daily self-check did not run", "a check at least every 26 h", "last check ${(i.now - i.lastCheck) / HOUR} h ago",
                emptyList(), cause = Incident.Cause.PROBABLE))
            // S06: a first check that never completed, told apart from a fresh start (only after 26 h).
            i.lastCheck == null && i.installedAt != null && i.now - i.installedAt > 26 * HOUR -> listOf(inc("checks-stale", "diagnostics",
                Severity.P2, "The first self-check never completed", "a first check within 26 h of installing diagnostics",
                "no check since ${(i.now - i.installedAt) / HOUR} h", emptyList(), "first", Incident.Cause.PROBABLE))
            else -> emptyList() } }
    )

    /** Runs every rule; a rule that throws is reported itself, never stops the others, and is NOT counted as evaluated. */
    fun run(input: Input, rules: List<Rule> = ALL): Result {
        val evaluated = mutableSetOf<String>()
        val found = rules.flatMap { r -> runCatching { r.check(input) }.onSuccess { evaluated += r.id }.getOrElse { e ->
            listOf(Incident(Incident.fingerprint("diagnostics", "rule-crashed", r.id), "diagnostics", "rule-crashed", Severity.P3,
                "Diagnostic rule ${r.id} failed", "rules never throw", e.javaClass.simpleName, emptyList(), Incident.Cause.CONFIRMED)) } }
        return Result(evaluated, found.map(Sanitize::incident))
    }
}
