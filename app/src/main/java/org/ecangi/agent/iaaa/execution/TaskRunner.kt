package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.ExecutionStore.StepState
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.json.JSONObject

/** Runs one tool: (succeeded, output). Exceptions are caught by TaskRunner. */
typealias StepExecutor = suspend (tool: String, args: JSONObject) -> Pair<Boolean, String>

/**
 * Part 2 §2: moves one task forward by one step, the same way whether the app is open or WorkManager runs it.
 * Before a step: the owner's Stop pauses the task; a step that needs his approval waits for it; a step that needs
 * him present (the phone's screen, other people) waits when nobody is watching. After a step: the tool's own
 * output decides whether it is done (StepVerifier); a failure is retried, waits, or stops (RetryPolicy).
 * When the last step is done the whole task is checked before it is called complete.
 */
object TaskRunner {
    enum class Outcome { NOTHING, STEP_DONE, WAITING_APPROVAL, RETRY_LATER, WAITING_RESOURCE, PAUSED, COMPLETED, FAILED }
    data class Env(val attended: Boolean, val stopped: Boolean, val now: Long, val jitter: Double = 0.0)

    suspend fun advance(store: ExecutionStore, id: String, workerId: String, env: Env, executor: StepExecutor): Outcome {
        var task = store.get(id) ?: return Outcome.NOTHING
        if (task.state.terminal) return Outcome.NOTHING
        if (env.stopped) return if (store.apply(id, Event.PAUSE, "STOPPED_BY_OWNER") { it.copy(lease = null) } != null) Outcome.PAUSED else Outcome.NOTHING
        if (task.state == State.RETRYING) {
            if ((task.retryAt ?: 0) > env.now) return Outcome.RETRY_LATER
            task = store.apply(id, Event.RETRY_DUE) { it.copy(retryAt = null) } ?: return Outcome.NOTHING
        }
        if (task.state == State.VERIFYING) return finish(store, id)
        if (task.state != State.QUEUED) return Outcome.NOTHING
        val step = task.current ?: return finish(store, id, Event.ALL_DONE)

        if (ExecutionPolicy.needsApproval(task, step))
            return store.apply(id, Event.NEEDS_APPROVAL, "${step.tool}: ${level(step.tool)}")?.let { Outcome.WAITING_APPROVAL } ?: Outcome.NOTHING
        if (!env.attended && !ExecutionPolicy.backgroundAllowed(step.tool))
            return store.apply(id, Event.NEEDS_APPROVAL, "${step.tool}: runs only while you are using the phone")?.let { Outcome.WAITING_APPROVAL } ?: Outcome.NOTHING

        val started = store.apply(id, Event.START, step.title) { t ->
            t.copy(lease = workerId, leaseAt = env.now, steps = t.steps.mapIndexed { i, s -> if (i == t.next) s.copy(state = StepState.RUNNING, attempts = s.attempts + 1) else s })
        } ?: return Outcome.NOTHING
        val attempts = started.current!!.attempts

        val (success, output) = try {
            executor(step.tool, runCatching { JSONObject(step.args) }.getOrDefault(JSONObject()))
        } catch (e: kotlinx.coroutines.CancellationException) {
            // The app or the worker was stopped mid-step: the step is taken again later (never counted as done).
            store.apply(id, Event.LEASE_LOST, "interrupted", guard = { it.lease == workerId }) { t -> t.copy(lease = null, steps = reset(t)) }
            throw e
        } catch (e: Exception) { false to "TOOL_FAILED:${e.javaClass.simpleName}: ${e.message.orEmpty()}" }

        val verdict = StepVerifier.verify(step.tool, success, output)
        if (verdict.ok) {
            val last = started.next + 1 >= started.steps.size
            store.apply(id, if (last) Event.ALL_DONE else Event.STEP_DONE, verdict.reason, guard = { it.lease == workerId }) { t ->
                t.copy(lease = null, next = t.next + 1, steps = t.steps.mapIndexed { i, s ->
                    if (i == t.next) s.copy(state = StepState.DONE, verified = true, output = ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT)) else s })
            } ?: return Outcome.NOTHING
            return if (last) finish(store, id) else Outcome.STEP_DONE
        }

        val kind = RetryPolicy.classify(output)
        val event = RetryPolicy.eventFor(kind, attempts)
        val failed = event == Event.GIVE_UP
        store.apply(id, event, verdict.reason, guard = { it.lease == workerId }) { t ->
            t.copy(lease = null, retryAt = if (event == Event.TRANSIENT_ERROR) env.now + RetryPolicy.delayMillis(attempts, env.jitter) else null,
                steps = t.steps.mapIndexed { i, s -> if (i != t.next) s else if (failed)
                    s.copy(state = StepState.FAILED, verified = false, output = ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT))
                    else s.copy(state = StepState.PENDING) })
        } ?: return Outcome.NOTHING
        if (failed) store.note(id, "report") { it.copy(report = StepVerifier.report(it)) }
        return when (event) {
            Event.TRANSIENT_ERROR -> Outcome.RETRY_LATER
            Event.RESOURCE_MISSING -> Outcome.WAITING_RESOURCE
            Event.NEEDS_APPROVAL -> Outcome.WAITING_APPROVAL
            Event.PAUSE -> Outcome.PAUSED
            else -> Outcome.FAILED
        }
    }

    /** The whole task is checked: complete only when every step is done and verified. */
    private fun finish(store: ExecutionStore, id: String, first: Event? = null): Outcome {
        if (first != null) store.apply(id, first) ?: return Outcome.NOTHING
        val t = store.get(id) ?: return Outcome.NOTHING
        val ok = StepVerifier.allVerified(t)
        store.apply(id, if (ok) Event.VERIFIED else Event.VERIFY_FAILED, if (ok) "all steps verified" else "some steps not verified") {
            it.copy(report = StepVerifier.report(it))
        } ?: return Outcome.NOTHING
        return if (ok) Outcome.COMPLETED else Outcome.FAILED
    }

    /** A step held longer than this by anyone is taken to be cut short (the app or worker died). */
    const val STALE_LEASE = 15 * 60_000L

    /**
     * After a restart: a task left RUNNING by a worker that no longer exists takes its step again. [alive] = the
     * lease of the caller itself (never its own); a lease held by someone else counts as dead only once stale.
     */
    fun recover(store: ExecutionStore, now: Long, alive: String? = null): Int = store.all().count { t ->
        t.state == State.RUNNING && t.lease != alive && now - (t.leaseAt ?: 0) >= STALE_LEASE &&
            store.apply(t.id, Event.LEASE_LOST, "the app was closed during this step", guard = { it.lease == t.lease }) { it.copy(lease = null, steps = reset(it)) } != null
    }

    /**
     * He approved what he was shown: a reversible step approves the task's reversible steps (once per task); any
     * other step approves that step only — never more than the prompt said.
     */
    fun approve(store: ExecutionStore, id: String, now: Long): Boolean = store.apply(id, Event.APPROVED, "approved by the owner") { t ->
        val reversible = t.current?.let { ExecutionPolicy.levelOf(it.tool) == ExecutionPolicy.Level.REVERSIBLE } == true
        t.copy(approvedAt = if (reversible) t.approvedAt ?: now else t.approvedAt, steps = t.steps.mapIndexed { i, s ->
            if (i == t.next && !reversible) s.copy(approvedAt = now) else s })
    } != null

    private fun reset(t: ExecutionStore.Task) = t.steps.mapIndexed { i, s -> if (i == t.next && s.state == StepState.RUNNING) s.copy(state = StepState.PENDING) else s }

    private fun level(tool: String) = when (ExecutionPolicy.levelOf(tool)) {
        ExecutionPolicy.Level.REVERSIBLE -> "one approval for this task"
        ExecutionPolicy.Level.PER_OPERATION -> "approval for this operation"
        else -> "not cleared"
    }
}
