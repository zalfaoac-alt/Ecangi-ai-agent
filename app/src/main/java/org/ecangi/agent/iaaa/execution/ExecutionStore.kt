package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/**
 * Part 2 §2: long tasks that survive the app being closed or the phone restarting. Encrypted like memory
 * (SecureJson). Every state change goes through TaskMachine and is written to the task's audit trail
 * (time, event, from → to, short detail); a change the machine refuses is not saved. Step outputs are kept short
 * and secrets are never stored.
 */
class ExecutionStore(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    /** DONE = done and verified by the tool's own output; EXECUTED = done, no independent proof (reported as such). */
    /**
     * PARTIAL = only part of what was asked was done ("N of M"): not done, so the task does not complete (re-audit
     * R-T5-04).
     */
    enum class StepState { PENDING, RUNNING, DONE, EXECUTED, PARTIAL, FAILED, SKIPPED, OUTCOME_UNKNOWN }
    data class Step(val id: String, val title: String, val tool: String, val args: String, val check: String,
                    val state: StepState = StepState.PENDING, val attempts: Int = 0, val output: String = "",
                    val verified: Boolean? = null, val approvedAt: Long? = null,
                    /**
                     * What exactly he approved (tool + arguments); a change of any argument makes the approval void.
                     */
                    val approvedHash: String = "",
                    /**
                     * When this step last started (approval validity is judged against it) and whether he confirmed an
                     * uncertain run.
                     */
                    val startedAt: Long? = null, val ownerConfirmed: Boolean = false,
                    /** When he approved it by [SteadyClock], which a change of the phone's date does not move. */
                    val approvedSteady: String = "")
    data class AuditEvent(val at: Long, val event: String, val from: String, val to: String, val detail: String)
    data class Task(val id: String, val goal: String, val ownerText: String, val state: State, val steps: List<Step>,
                    val next: Int = 0, val approvedAt: Long? = null, val retryAt: Long? = null, val lease: String? =
                        null, val leaseAt: Long? = null,
                    val created: Long = 0, val updated: Long = 0, val audit: List<AuditEvent> = emptyList(),
                        val report: String = "",
                    /** The plan he approved once for its reversible steps (any change to the plan voids it). */
                    val approvedPlan: String = "",
                    /**
                     * T7: the goal this task serves, its priority (TaskOrder), the tasks it waits for, its deadline.
                     */
                    val goalId: String = "", val priority: Int = TaskOrder.NORMAL, val dependsOn: List<String> =
                        emptyList(),
                    val deadline: Long? = null,
                    /**
                     * He confirmed a result that had no independent proof, so tasks after it may start (audit T7-002).
                     */
                    val resultConfirmed: Boolean = false, val planVersion: Int = 1, val goalMetadata: String = "",
                    /** Exact owner-selected chat scope; legacy tasks stay outside projects, never wildcard access. */
                    val project: String = "") {
        val current: Step? get() = steps.getOrNull(next)
    }

    companion object {

        /** How the note of a task begins that ended because an earlier one did not complete. */
        const val BLOCKED = "blocked:"
        const val MAX_OUTPUT = 2000
        const val MAX_AUDIT = 200
        const val MAX_FINISHED = 30
        const val GOAL_RETENTION = 90L * 24 * 60 * 60_000
        private val LOCK = Any()
        private val changes = MutableStateFlow(0L)
        /** Advisory UI wakeup only. Task truth is re-read from the durable store. */
        internal val revision = changes.asStateFlow()
        fun clean(text: String, max: Int) = if (SecretFilter.isSecret(text)) "[hidden: looked like a secret]" else
            text.take(max).dropLastWhile(Char::isHighSurrogate)
    }

    fun all(): List<Task> = synchronized(LOCK) { read() }
    fun get(id: String): Task? = all().firstOrNull { it.id == id }

    /** A checked plan becomes a task (CREATED → PLANNED). */
    fun create(goal: String, ownerText: String, steps: List<Step>, goalId: String = "", priority: Int =
        TaskOrder.NORMAL,
               dependsOn: List<String> = emptyList(), deadline: Long? = null, project: String = ""): Task =
                   synchronized(LOCK) {
        require(steps.isNotEmpty()) { "a task needs a step" }
        val t = now()
        val task = Task(UUID.randomUUID().toString(), clean(goal, 500), clean(ownerText, 2000), State.CREATED, steps,
            created = t, updated = t,
            goalId = goalId, priority = priority, dependsOn = dependsOn, deadline = deadline, project = project)
        val planned = move(task, Event.PLAN_READY, "${steps.size} steps") ?: error("plan refused")
        // Finished tasks beyond the last MAX_FINISHED are dropped so the file stays small.
        write(prune(read()) + planned); planned
    }

    /**
     * Finished tasks beyond the last MAX_FINISHED are dropped, except those a live task still depends on (audit
     * T7-001).
     */
    private fun prune(all: List<Task>): List<Task> {
        val needed = all.filterNot { it.state.terminal }.flatMap { it.dependsOn }.toSet()
        val latest = all.filter { it.goalId.isNotBlank() }.groupBy { it.goalId }.mapValues {
            (_, ts) -> ts.maxOf { it.planVersion } }
        val old = now() - GOAL_RETENTION
        // Evidence of a goal's current plan is kept (repair and review need it), but not forever and not for replaced
        // plans.
        val done = all.filter { it.state.terminal && it.id !in needed &&
            (it.goalId.isBlank() || it.planVersion < (latest[it.goalId] ?: 0) || it.updated < old) }
        return all - done.dropLast(MAX_FINISHED).toSet()
    }

    data class Spec(val goal: String, val steps: List<Step>, val priority: Int, val after: List<Int>)

    /**
     * Audit T7-004: every task of a goal plan is saved in ONE write, already linked, each either queued or waiting for
     * his approval ([needsApproval]); a cut in the middle leaves either the whole plan or nothing.
     */
    fun createAll(specs: List<Spec>, ownerText: String, goalId: String, version: Int, deadline: Long?,
                  needsApproval: (Task) -> Boolean): List<Task> = replacePlan(
                      specs, ownerText, goalId, version, deadline, needsApproval = needsApproval)!!

    /**
     * Re-audit R-T7-01: replanning is ONE locked transaction — refused (null) if a step of the goal is running or its
     * outcome is unknown; otherwise the old plan's live tasks are cancelled and the new plan saved in the same write,
     * so the worker (same lock) can never start a step of a replaced plan.
     */
    fun replacePlan(specs: List<Spec>, ownerText: String, goalId: String, version: Int, deadline: Long?,
                    goalMetadata: String = "", project: String = "", needsApproval: (Task) -> Boolean): List<Task>? =
                        synchronized(LOCK) {
        require(specs.isNotEmpty() && specs.all { it.steps.isNotEmpty() })
        val current = read()
        if (goalId.isNotBlank() && current.any { it.goalId == goalId &&
            it.project != project }) return@synchronized null
        if (current.any { it.goalId == goalId && goalId.isNotBlank() &&
            it.planVersion >= version }) return@synchronized null
        val old = current.filter { it.goalId == goalId && goalId.isNotBlank() && !it.state.terminal }
        if (old.any { it.state == State.RUNNING || it.state == State.OUTCOME_UNKNOWN }) return@synchronized null
        val kept = current.map { c -> if (c in old) move(c, Event.CANCEL, "replaced by plan v$version") ?: c else c }
        val t = now(); val ids = specs.map { UUID.randomUUID().toString() }
        val made = specs.mapIndexed { i, s ->
            val task = Task(ids[i], clean(s.goal, 500), clean(ownerText, 2000), State.CREATED, s.steps, created = t,
                updated = t,
                goalId = goalId, priority = s.priority, dependsOn = s.after.map { ids[it] }, deadline = deadline,
                    planVersion = version,
                goalMetadata = goalMetadata, project = project)
            val planned = move(task, Event.PLAN_READY, "${s.steps.size} steps, plan v$version") ?: error("plan refused")
            val needs = needsApproval(planned)
            move(planned, if (needs) Event.NEEDS_APPROVAL else Event.QUEUE, if (needs) "plan shown to the owner" else
                "reading only") ?: planned
        }
        write(prune(kept) + made); made
    }

    /**
     * Applies [event] (with an optional [edit] of the task) only when TaskMachine allows it from the current state.
     * Returns the saved task, or null when the task is unknown or the move is not allowed (nothing written).
     */
    fun apply(id: String, event: Event, detail: String = "", guard: (Task) -> Boolean = { true }, edit: (Task) -> Task = { it }): Task? = synchronized(LOCK) {
        val list = read().toMutableList()
        val i = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return@synchronized null
        if (event == Event.START && !TaskOrder.ready(list[i], list)) return@synchronized null
        val current = list[i]
        if (!guard(current)) return@synchronized null   // e.g. the step is no longer this worker's (lease)
        // Once the lease is saved the operation might already have acted. Neither Pause nor Cancel proves that it
        // stopped.
        val stopDuringPossibleEffect = event in setOf(Event.PAUSE, Event.CANCEL) && current.state == State.RUNNING &&
            current.current?.let { ExecutionPolicy.consequential(it.tool) } == true
        // Cancelling the remaining plan cannot erase unresolved evidence of a possible external effect.
        val cancelAlreadyUncertain = event == Event.CANCEL && current.state == State.OUTCOME_UNKNOWN
        val resumeLegacyPause = event == Event.RESUME && current.state == State.PAUSED &&
            current.current?.let { ExecutionPolicy.consequential(it.tool) &&
                (it.state == StepState.RUNNING || current.lease != null) } == true
        val uncertain = stopDuringPossibleEffect || resumeLegacyPause || cancelAlreadyUncertain
        val changed = if (uncertain) retainUnknownEffect(current) else edit(current)
        if (changed.project != current.project) return@synchronized null
        val effective = if (uncertain) Event.UNCERTAIN else event
        val moved = move(changed, effective, detail, from = current.state) ?: return@synchronized null
        list[i] = moved; write(list); moved
    }

    private fun retainUnknownEffect(task: Task): Task {
        val revokePlan = task.current?.let { ExecutionPolicy.levelOf(it.tool) } == ExecutionPolicy.Level.REVERSIBLE
        val held = task.copy(
            lease = null, leaseAt = null, retryAt = null,
            approvedAt = if (revokePlan) null else task.approvedAt,
            approvedPlan = if (revokePlan) "" else task.approvedPlan,
            steps = task.steps.mapIndexed { index, step ->
                if (index != task.next) step else step.copy(state = StepState.OUTCOME_UNKNOWN,
                    verified = null, approvedAt = null, approvedHash = "", ownerConfirmed = false)
            }
        )
        return held.copy(report = StepVerifier.report(held))
    }

    internal enum class DispatchClaim { ALLOW, STALE, HELD }

    /** Re-read the lease and spend consequential attempts under the same lock as task edits. */
    internal fun claimDispatch(started: Task, matches: (Task) -> Boolean): DispatchClaim = synchronized(LOCK) {
        val task = read().firstOrNull { it.id == started.id } ?: return@synchronized DispatchClaim.STALE
        val step = task.current ?: return@synchronized DispatchClaim.STALE
        if (!matches(task)) return@synchronized DispatchClaim.STALE
        if (!ExecutionPolicy.consequential(step.tool)) return@synchronized DispatchClaim.ALLOW
        val ledger = TaskDispatchFence(File(file.path + ".dispatch"))
        if (runCatching { ledger.spend(task, step) }.getOrDefault(false)) DispatchClaim.ALLOW else DispatchClaim.HELD
    }

    /** Called again at the actual executor boundary, after any Stop callback and while holding the store lock. */
    internal fun dispatchCurrent(started: Task, matches: (Task) -> Boolean): Boolean = synchronized(LOCK) {
        read().firstOrNull { it.id == started.id }?.let(matches) == true
    }

    /** Changes a task without a state change (a step's output, approval of one step), with an audit line. */
    fun note(id: String, what: String, guard: (Task) -> Boolean = { true }, edit: (Task) -> Task): Task? = synchronized(LOCK) {
        val list = read().toMutableList()
        val i = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return@synchronized null
        if (!guard(list[i])) return@synchronized null
        val t = edit(list[i]); if (t.project != list[i].project) return@synchronized null
        val e = AuditEvent(now(), what, t.state.name, t.state.name, "")
        list[i] = t.copy(updated = now(), audit = (t.audit + e).takeLast(MAX_AUDIT)); write(list); list[i]
    }

    fun delete(id: String): Boolean = synchronized(LOCK) {
        val before = read()
        val target = before.firstOrNull { it.id == id }
        if (target != null && target.goalId.isNotBlank() &&
            target.planVersion >= before.filter { it.goalId == target.goalId }.maxOf { it.planVersion }) return@synchronized false
        if (before.any { !it.state.terminal && id in it.dependsOn }) return@synchronized false   // a live task still needs it
        val after = before.filterNot { it.id == id && it.state.terminal }
        if (after.size == before.size) false else { write(after); true }
    }

    private fun move(task: Task, event: Event, detail: String, from: State = task.state): Task? {
        val to = TaskMachine.next(from, event) ?: return null
        val e = AuditEvent(now(), event.name, from.name, to.name, clean(detail, 200))
        return task.copy(state = to, updated = now(), audit = (task.audit + e).takeLast(MAX_AUDIT))
    }

    private fun read(): List<Task> {
        // A previous task generation may still authorize an operation that has already happened.
        // Preserve it for explicit recovery, but do not load or modify tasks from it automatically.
        if (!file.exists()) {
            if (listOf(".prev", ".tmp", ".prev.tmp").any { File(file.path + it).exists() }) {
                throw SecureJson.Damaged("task store missing but a previous or unfinished generation exists")
            }
            return emptyList()
        }
        return try {
            val input = JSONTokener(SecureJson.decode(file.readBytes()))
            val rows = input.nextValue() as? JSONArray ?: error("task store is not a task array")
            check(input.nextClean() == '\u0000') { "trailing data in task store" }
            val tasks = (0 until rows.length()).map { decode(rows.getJSONObject(it)) }
            check(tasks.all { it.id.isNotBlank() && it.steps.isNotEmpty() && it.next in 0..it.steps.size } &&
                tasks.map { it.id }.toSet().size == tasks.size) { "invalid or duplicate task rows" }
            tasks
        } catch (e: Exception) {
            throw SecureJson.Damaged("current task store is unreadable; previous generation was not opened", e)
        }
    }

    private fun write(list: List<Task>) {
        SecureJson.write(file, JSONArray().apply { list.forEach { put(encode(it)) } }.toString())
        changes.value += 1
    }

    private fun encode(t: Task) = JSONObject().put("id", t.id).put("goal", t.goal).put("owner", t.ownerText).put("state", t.state.name)
        .put("next", t.next).put("approvedAt", t.approvedAt).put("retryAt", t.retryAt).put("lease", t.lease).put("leaseAt", t.leaseAt)
        .put("created", t.created).put("updated", t.updated).put("report", t.report).put("approvedPlan", t.approvedPlan)
        .put("goalId", t.goalId).put("priority", t.priority).put("deadline", t.deadline).put("dependsOn", JSONArray(t.dependsOn))
        .put("confirmed", t.resultConfirmed).put("planVersion", t.planVersion).put("goalMetadata", t.goalMetadata).put("project", t.project)
        .put("steps", JSONArray().apply { t.steps.forEach { s -> put(JSONObject().put("id", s.id).put("title", s.title).put("tool", s.tool)
            .put("args", s.args).put("check", s.check).put("state", s.state.name).put("attempts", s.attempts)
            .put("output", s.output).put("verified", s.verified).put("approvedAt", s.approvedAt).put("approvedHash", s.approvedHash)
            .put("startedAt", s.startedAt).put("ownerConfirmed", s.ownerConfirmed).put("approvedSteady", s.approvedSteady)) } })
        .put("audit", JSONArray().apply { t.audit.forEach { e -> put(JSONObject().put("at", e.at).put("event", e.event)
            .put("from", e.from).put("to", e.to).put("detail", e.detail)) } })

    private fun JSONObject.long(k: String) = if (has(k) && !isNull(k)) getLong(k) else null

    private fun decode(o: JSONObject): Task {
        val s = o.getJSONArray("steps"); val a = o.optJSONArray("audit") ?: JSONArray()
        return Task(o.getString("id"), o.getString("goal"), o.optString("owner"), State.valueOf(o.getString("state")),
            (0 until s.length()).map { i -> s.getJSONObject(i).let { x -> Step(x.getString("id"), x.getString("title"), x.getString("tool"),
                x.optString("args", "{}"), x.optString("check"), StepState.valueOf(x.getString("state")), x.optInt("attempts"),
                x.optString("output"), if (x.has("verified") && !x.isNull("verified")) x.getBoolean("verified") else null, x.long("approvedAt"),
                x.optString("approvedHash"), x.long("startedAt"), x.optBoolean("ownerConfirmed"), x.optString("approvedSteady")) } },
            o.optInt("next"), o.long("approvedAt"), o.long("retryAt"), o.optString("lease").takeIf { o.has("lease") && !o.isNull("lease") }, o.long("leaseAt"),
            o.optLong("created"), o.optLong("updated"),
            (0 until a.length()).map { i -> a.getJSONObject(i).let { e -> AuditEvent(e.getLong("at"), e.getString("event"),
                e.getString("from"), e.getString("to"), e.optString("detail")) } }, o.optString("report"), o.optString("approvedPlan"),
            o.optString("goalId"), o.optInt("priority", TaskOrder.NORMAL),
            (o.optJSONArray("dependsOn") ?: JSONArray()).let { d -> (0 until d.length()).map { d.getString(it) } }, o.long("deadline"),
            o.optBoolean("confirmed"), o.optInt("planVersion", 1), o.optString("goalMetadata"), o.opt("project") as? String ?: "")
    }
}
