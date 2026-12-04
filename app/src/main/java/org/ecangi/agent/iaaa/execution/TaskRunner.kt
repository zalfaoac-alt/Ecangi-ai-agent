package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.util.concurrent.ConcurrentHashMap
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
    enum class Outcome { NOTHING, STEP_DONE, WAITING_APPROVAL, RETRY_LATER, WAITING_RESOURCE, PAUSED, COMPLETED, AWAITING_CONFIRMATION, FAILED, UNKNOWN, CANCELLED }
    data class Env(val attended: Boolean, val stopped: Boolean, val now: Long, val jitter: Double = 0.0)

    private val activeSteps = ConcurrentHashMap<String, Job>()

    fun cancel(store: ExecutionStore, id: String): Boolean {
        store.requestCancel(id) ?: return false
        activeSteps[id]?.cancel(CancellationException("Task cancelled by the owner"))
        return true
    }

    fun pause(store: ExecutionStore, id: String): Boolean {
        val t = store.get(id) ?: return false
        val step = t.current
        val active = activeSteps[id]
        val saved = if (t.state == State.RUNNING && step != null)
            interrupted(store, id, step, t.lease, "paused by the owner", pause = true)
        else store.apply(id, Event.PAUSE, "paused by the owner", guard = { it == t })
        if (saved == null) return false
        active?.cancel(CancellationException("Task paused by the owner"))
        return true
    }

    private val stoppableStates = setOf(State.QUEUED, State.RETRYING, State.WAITING_FOR_RESOURCE, State.VERIFYING)

    fun pauseQueuedAfterStop(store: ExecutionStore): List<ExecutionStore.Task> = store.all().mapNotNull { task ->
        if (task.state !in stoppableStates) null else store.apply(task.id, Event.PAUSE, "STOPPED_BY_OWNER",
            guard = { it == task }) { it.copy(lease = null) }
    }

    suspend fun advanceUntilStop(store: ExecutionStore, id: String, workerId: String, env: Env,
                                 executor: StepExecutor): Outcome {
        suspend fun onStop() = when (store.get(id)?.state) {
            State.OUTCOME_UNKNOWN -> Outcome.UNKNOWN
            State.PAUSED -> Outcome.PAUSED
            State.CANCELLED -> Outcome.CANCELLED
            else -> advance(store, id, workerId, env.copy(stopped = true), executor)
        }
        return ScreenPolicy.withTaskStop(onStop = ::onStop) { isStopped ->
            val result = advanceInternal(store, id, workerId, env, isStopped, executor)
            if (isStopped()) onStop() else result
        }
    }

    suspend fun advance(store: ExecutionStore, id: String, workerId: String, env: Env, executor: StepExecutor): Outcome =
        advanceInternal(store, id, workerId, env, { false }, executor)

    private suspend fun advanceInternal(store: ExecutionStore, id: String, workerId: String, env: Env,
                                        stopRequested: () -> Boolean, executor: StepExecutor): Outcome {
        var task = store.get(id) ?: return Outcome.NOTHING
        if (task.state.terminal || activeSteps.containsKey(id)) return Outcome.NOTHING
        if (env.stopped || stopRequested()) return if (task.state in stoppableStates &&
            store.apply(id, Event.PAUSE, "STOPPED_BY_OWNER", guard = { it == task }) { it.copy(lease = null) } != null)
            Outcome.PAUSED else Outcome.NOTHING
        if (!TaskOrder.ready(task, store.all())) return Outcome.NOTHING
        if (task.state == State.RETRYING) {
            if ((task.retryAt ?: 0) > env.now) return Outcome.RETRY_LATER
            task = store.apply(id, Event.RETRY_DUE) { it.copy(retryAt = null) } ?: return Outcome.NOTHING
        }
        if (task.state == State.VERIFYING) return finish(store, id)
        if (task.state != State.QUEUED) return Outcome.NOTHING
        val step = task.current ?: return finish(store, id, Event.ALL_DONE)
        if (!StepVerifier.prerequisitesVerified(task))
            return if (store.apply(id, Event.ALL_DONE, "a prior step has no check evidence", guard = { it == task }) != null) finish(store, id) else Outcome.NOTHING
        if (ExecutionPolicy.needsApproval(task, step, env.now))   // checked right before it runs, against exactly these arguments
            return store.apply(id, Event.NEEDS_APPROVAL, "${step.tool}: ${level(step.tool)}")?.let { Outcome.WAITING_APPROVAL } ?: Outcome.NOTHING
        if (!env.attended && !ExecutionPolicy.backgroundAllowed(step.tool))
            return store.apply(id, Event.NEEDS_APPROVAL, "${step.tool}: runs only while you are using the phone")?.let { Outcome.WAITING_APPROVAL } ?: Outcome.NOTHING

        val started = store.apply(id, Event.START, step.title, guard = { it == task && !stopRequested() }) { t ->
            t.copy(lease = workerId, leaseAt = env.now, steps = t.steps.mapIndexed { i, s -> if (i == t.next) s.copy(state = StepState.RUNNING, attempts = s.attempts + 1, startedAt = env.now) else s })
        } ?: return Outcome.NOTHING
        val attempt = requireNotNull(started.current)
        val attempts = attempt.attempts
        val canCommit: (ExecutionStore.Task) -> Boolean = { sameAttempt(it, attempt, workerId) && !stopRequested() }

        val (success, output) = try {
            val result = coroutineScope {
                val operation = async(start = CoroutineStart.LAZY) {
                    val latest = store.get(id)
                    if (latest == null || !canCommit(latest))
                        throw CancellationException("No longer allowed to run this step")
                    executor(step.tool, runCatching { JSONObject(step.args) }.getOrDefault(JSONObject()))
                }
                if (activeSteps.putIfAbsent(id, operation) != null) {
                    operation.cancel()
                    throw CancellationException("Another operation is still unwinding")
                }
                try { operation.await() } finally {
                    // A blocking platform write may still be unwinding after await() was cancelled.
                    operation.invokeOnCompletion { activeSteps.remove(id, operation) }
                }
            }
            currentCoroutineContext().ensureActive()
            if (stopRequested()) throw CancellationException("Stopped before reporting the result")
            result
        } catch (e: CancellationException) {
            val current = store.get(id)
            if (current?.state in setOf(State.PAUSED, State.OUTCOME_UNKNOWN, State.CANCELLED)) {
                currentCoroutineContext().ensureActive()
                return when (current?.state) {
                    State.OUTCOME_UNKNOWN -> Outcome.UNKNOWN
                    State.PAUSED -> Outcome.PAUSED
                    else -> Outcome.CANCELLED
                }
            }
            // Stopped mid-step: a reading step is simply taken again; a step that changes something may already have
            // acted, so it is marked "outcome unknown" and never repeated on its own (he checks and decides).
            interrupted(store, id, attempt, workerId, "interrupted mid-step")
            throw e
        } catch (e: Exception) { false to "TOOL_FAILED:${e.javaClass.simpleName}: ${e.message.orEmpty()}" }

        val verdict = StepVerifier.verifyStep(step, success, output)
        if (verdict.ok) {
            val last = started.next + 1 >= started.steps.size
            val stopPlan = verdict.status == StepVerifier.Status.PARTIAL || (!last && !verdict.verified)
            store.apply(id, if (stopPlan) Event.GIVE_UP else if (last) Event.ALL_DONE else Event.STEP_DONE, verdict.reason, guard = canCommit) { t ->
                t.copy(lease = null, next = t.next + 1, steps = t.steps.mapIndexed { i, s ->
                    if (i == t.next) s.copy(state = when { verdict.verified -> StepState.DONE
                            verdict.status == StepVerifier.Status.PARTIAL -> StepState.PARTIAL; else -> StepState.EXECUTED },
                        verified = if (verdict.verified) true else if (verdict.status == StepVerifier.Status.PARTIAL) false else null, output = if (s.tool == ResearchStep.TOOL) "" else ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT),
                        citations = if (s.tool == ResearchStep.TOOL) output else s.citations) else s })
            } ?: run {
                if (stopRequested()) {
                    interrupted(store, id, attempt, workerId, "stopped before the result could be committed")
                    throw CancellationException("Stopped before the result could be committed")
                }
                return Outcome.NOTHING
            }
            if (stopPlan) {
                store.note(id, "unproven or partial step; remaining steps blocked") { it.copy(report = StepVerifier.report(it)) }
                return Outcome.FAILED
            }
            return if (last && !stopRequested()) finish(store, id) else Outcome.STEP_DONE
        }

        val kind = RetryPolicy.classify(output)
        if (kind == RetryPolicy.Kind.STOPPED || stopRequested()) {
            val paused = interrupted(store, id, attempt, workerId, "STOPPED_BY_OWNER", pause = true)
            return when (paused?.state) {
                State.PAUSED -> Outcome.PAUSED
                State.OUTCOME_UNKNOWN -> Outcome.UNKNOWN
                else -> Outcome.NOTHING
            }
        }
        // A step that changes something and failed for a reason other than the safety gate may still have acted
        // (a timeout after the server did it): never retried on its own — he is asked.
        if (ExecutionPolicy.consequential(step.tool) && verdict.failure == StepVerifier.Failure.TOOL_ERROR &&
            kind != RetryPolicy.Kind.DENIED) {
            interrupted(store, id, attempt, workerId, verdict.reason)
            return Outcome.UNKNOWN
        }
        val event = RetryPolicy.eventFor(kind, attempts)
        val failed = event == Event.GIVE_UP
        store.apply(id, event, verdict.reason, guard = canCommit) { t ->
            t.copy(lease = null, retryAt = if (event == Event.TRANSIENT_ERROR) env.now + RetryPolicy.delayMillis(attempts, env.jitter) else null,
                steps = t.steps.mapIndexed { i, s -> if (i != t.next) s else if (failed)
                    s.copy(state = StepState.FAILED, verified = false, output = ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT))
                    else s.copy(state = StepState.PENDING, output = if (kind == RetryPolicy.Kind.RESOURCE)
                        ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT) else s.output) })   // what it waits for
        } ?: run {
            if (stopRequested()) interrupted(store, id, attempt, workerId, "stopped before reporting failure", pause = true)
            return Outcome.NOTHING
        }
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
        // B03: COMPLETED only when every step is proven. Done without proof waits for his acceptance; never "completed".
        val proven = StepVerifier.allVerified(t)
        val done = StepVerifier.allDone(t)
        val event = when { proven -> Event.VERIFIED; done -> Event.VERIFY_UNPROVEN; else -> Event.VERIFY_FAILED }
        val reason = when { proven -> "all steps verified"; done -> "done, but some steps lack independent proof: waiting for his acceptance"; else -> "some steps not done" }
        store.apply(id, event, reason) { it.copy(report = StepVerifier.report(it)) } ?: return Outcome.NOTHING
        return when { proven -> Outcome.COMPLETED; done -> Outcome.AWAITING_CONFIRMATION; else -> Outcome.FAILED }
    }

    fun acceptResult(store: ExecutionStore, id: String): Boolean =
        store.apply(id, Event.ACCEPTED_BY_OWNER, "accepted by the owner") { it.copy(resultConfirmed = true) } != null

    const val STALE_LEASE = 15 * 60_000L

    /**
     * After a restart: a task left RUNNING by a worker that no longer exists takes its step again. [alive] = the
     * lease of the caller itself (never its own); a lease held by someone else counts as dead only once stale.
     */
    fun recover(store: ExecutionStore, now: Long, alive: String? = null): Int = recoverChanges(store, now, alive).size

    fun recoverChanges(store: ExecutionStore, now: Long, alive: String? = null): List<ExecutionStore.Task> = store.all().mapNotNull { t ->
        val step = t.current
        if (t.state != State.RUNNING || step == null || (alive != null && t.lease == alive) ||
            activeSteps.containsKey(t.id) || now - (t.leaseAt ?: 0) < STALE_LEASE) null
        else interrupted(store, t.id, step, t.lease, "the app was closed during this step")
    }

    private fun sameAttempt(t: ExecutionStore.Task, step: ExecutionStore.Step, holder: String?) =
        t.state == State.RUNNING && t.lease == holder && t.current?.let { it.id == step.id && it.attempts == step.attempts } == true
    private fun interrupted(store: ExecutionStore, id: String, step: ExecutionStore.Step, holder: String?, why: String,
                            pause: Boolean = false): ExecutionStore.Task? {
        val sameStep: (ExecutionStore.Task) -> Boolean = { sameAttempt(it, step, holder) }
        if (!ExecutionPolicy.consequential(step.tool))
            return store.apply(id, if (pause) Event.PAUSE else Event.LEASE_LOST, why, guard = sameStep) {
                it.copy(lease = null, steps = reset(it))
            }
        return store.apply(id, Event.UNCERTAIN, why, guard = sameStep) { t ->
            val changed = t.copy(state = State.OUTCOME_UNKNOWN, lease = null, steps = t.steps.mapIndexed { i, s ->
                if (i == t.next) s.copy(state = StepState.OUTCOME_UNKNOWN, approvedAt = null, approvedHash = "") else s })
            changed.copy(report = StepVerifier.report(changed))
        }
    }

    /** He checked the uncertain step: [happened] = it did (go on), else it did not (run it again, after a fresh approval). */
    fun resolveUnknown(store: ExecutionStore, id: String, happened: Boolean, shown: ExecutionStore.Step): Boolean {
        if (activeSteps.containsKey(id)) return false
        val before = store.get(id) ?: return false
        val current = before.current ?: return false
        if (before.state != State.OUTCOME_UNKNOWN || current.id != shown.id || current.attempts != shown.attempts ||
            ExecutionPolicy.stepHash(current) != ExecutionPolicy.stepHash(shown)) return false
        if (before.cancelAfterReconciliation) {
            val detail = if (happened) "owner confirmed the step took effect; remaining work cancelled"
                else "owner confirmed the step did not take effect; remaining work cancelled"
            return store.apply(id, Event.CANCEL, detail, guard = { it == before }) { t ->
                t.copy(cancelAfterReconciliation = false, report = detail, steps = t.steps.mapIndexed { i, step ->
                    if (i != t.next) step else step.copy(state = if (happened) StepState.EXECUTED else StepState.SKIPPED,
                        ownerConfirmed = true)
                })
            } != null
        }
        return store.apply(id, if (happened) Event.OWNER_CONFIRMED_DONE else Event.OWNER_RETRY,
            if (happened) "he confirmed it happened" else "he asked to run it again", guard = { it == before }) { t ->
            t.copy(next = if (happened) t.next + 1 else t.next, steps = t.steps.mapIndexed { i, step ->
                if (i != t.next) step else if (happened) step.copy(state = StepState.EXECUTED, verified = null, ownerConfirmed = true)
                else step.copy(state = StepState.PENDING)
            })
        } != null
    }

    /**
     * He approved what he was shown: a reversible step approves the task's reversible steps (once per task); any
     * other step approves that step only — never more than the prompt said.
     */
    fun approve(store: ExecutionStore, id: String, now: Long, shownStepId: String, shownHash: String): Boolean {
        // Corrective register R03: approve only the exact step he was shown (id and argument hash), atomically.
        val before = store.get(id) ?: return false
        val shown = before.current ?: return false
        if (shown.id != shownStepId || ExecutionPolicy.stepHash(shown) != shownHash) return false
        return store.apply(id, Event.APPROVED, "approved by the owner", guard = { it.current?.id == shownStepId && ExecutionPolicy.stepHash(it.current!!) == shownHash }) { t ->
            val reversible = t.current?.let { ExecutionPolicy.levelOf(it.tool) == ExecutionPolicy.Level.REVERSIBLE } == true
            // Bound to exactly what he saw: the plan (reversible) or this operation with these arguments.
            t.copy(approvedAt = if (reversible) now else t.approvedAt, approvedPlan = if (reversible) ExecutionPolicy.planHash(t) else t.approvedPlan,
                steps = t.steps.mapIndexed { i, s -> if (i == t.next && !reversible) s.copy(approvedAt = now, approvedHash = ExecutionPolicy.stepHash(s)) else s })
        } != null
    }

    private fun reset(t: ExecutionStore.Task) = t.steps.mapIndexed { i, s -> if (i == t.next && s.state == StepState.RUNNING) s.copy(state = StepState.PENDING) else s }

    private fun level(tool: String) = when (ExecutionPolicy.levelOf(tool)) {
        ExecutionPolicy.Level.REVERSIBLE -> "one approval for this task"
        ExecutionPolicy.Level.PER_OPERATION -> "approval for this operation"
        ExecutionPolicy.Level.FREE, ExecutionPolicy.Level.READ -> "no approval needed"
        else -> "not cleared"
    }
}
