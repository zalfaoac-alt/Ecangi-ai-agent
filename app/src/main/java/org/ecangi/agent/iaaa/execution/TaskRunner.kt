package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.ExecutionStore.StepState
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.json.JSONObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.modules.WorkLease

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
    enum class Outcome { NOTHING, STEP_DONE, WAITING_APPROVAL, RETRY_LATER, WAITING_RESOURCE, PAUSED, COMPLETED,
        FAILED, UNKNOWN }
    data class Env(val attended: Boolean, val stopped: Boolean, val now: Long, val jitter: Double = 0.0,
                   val stopNow: () -> Boolean = { false }, val boundAuditId: String? = null) {
        fun isStopped(): Boolean = stopped || stopNow()
    }

    /** A wait longer than any there is means the date was moved back: the try is due. */
    fun retryDue(task: ExecutionStore.Task, now: Long): Boolean = (
        task.retryAt ?: 0) - now !in 1..RetryPolicy.CAP_MILLIS

    suspend fun advance(store: ExecutionStore, id: String, workerId: String, env: Env,
        executor: StepExecutor): Outcome {
        if (org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.effectsBlocked(
            kotlin.coroutines.coroutineContext, env.boundAuditId))
            return Outcome.NOTHING
        var task = store.get(id) ?: return Outcome.NOTHING
        if (!TaskOrder.ready(task, store.all())) return Outcome.NOTHING
        if (task.state.terminal) return Outcome.NOTHING
        if (env.isStopped()) return pauseForStop(store, id)
        if (task.state == State.RETRYING) {
            if (!retryDue(task, env.now)) return Outcome.RETRY_LATER
            task = store.apply(id, Event.RETRY_DUE) { it.copy(retryAt = null) } ?: return Outcome.NOTHING
        }
        if (task.state == State.VERIFYING) return finish(store, id)
        if (task.state != State.QUEUED) return Outcome.NOTHING
        val step = task.current ?: return finish(store, id, Event.ALL_DONE)

        // checked right before it runs, against exactly these arguments
        if (ExecutionPolicy.needsApproval(task, step, env.now))
            return store.apply(id, Event.NEEDS_APPROVAL, "${step.tool}: ${level(step.tool)}")?.let {
                Outcome.WAITING_APPROVAL } ?: Outcome.NOTHING
        // Alone in the background only for what he asked in his own words: a task without them waits for him.
        if (!env.attended && (task.ownerText.isBlank() || !ExecutionPolicy.backgroundAllowed(step.tool)))
            return store.apply(id, Event.NEEDS_APPROVAL, "${step.tool}: runs only while you are using the phone")
                ?.let { Outcome.WAITING_APPROVAL } ?: Outcome.NOTHING

        val started = store.apply(id, Event.START, step.title, guard = { it == task }) { t ->
            t.copy(lease = workerId, leaseAt = env.now, steps =
                t.steps.mapIndexed { i, s -> if (i == t.next) s.copy(state = StepState.RUNNING, attempts = s.attempts +
                1, startedAt = env.now, output = "") else s })
        } ?: return Outcome.NOTHING
        val attempts = started.current!!.attempts

        val arguments = runCatching { JSONObject(step.args) }.getOrDefault(JSONObject())
        if (env.isStopped()) return pauseForStop(store, id, started)
        when (store.claimDispatch(started) { sameAttempt(it, started) }) {
            ExecutionStore.DispatchClaim.STALE -> return Outcome.NOTHING
            ExecutionStore.DispatchClaim.HELD -> return if (interrupted(store, started,
                "dispatch could not be certified as new; check whether it already happened")) Outcome.UNKNOWN else
                    Outcome.NOTHING
            ExecutionStore.DispatchClaim.ALLOW -> Unit
        }
        val (success, output) = try {
            currentCoroutineContext().ensureActive()
            if (env.isStopped()) return pauseForStop(store, id, started)
            // A cancellation can occur after the durable claim or during a Stop callback.
            // Distinguish stale attempts and carry the lease into actual native/provider calls.
            if (!store.dispatchCurrent(started) { sameAttempt(it, started) })
                return if (store.get(id)?.state == State.OUTCOME_UNKNOWN) Outcome.UNKNOWN else Outcome.NOTHING
            withContext(WorkLease.joined { !env.isStopped() && store.dispatchCurrent(started) {
                sameAttempt(it, started) } }) {
                WorkLease.require()
                executor(step.tool, arguments)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Stopped mid-step: a reading step is simply taken again; a step that changes something may already have
            // acted, so it is marked "outcome unknown" and never repeated on its own (he checks and decides).
            interrupted(store, started, "interrupted mid-step")
            throw e
        } catch (e: Exception) { false to "TOOL_FAILED:${e.javaClass.simpleName}: ${e.message.orEmpty()}" }

        val verdict = StepVerifier.verify(step.tool, success, output, runCatching { JSONObject(step.args) }.getOrNull())
        if (!success || verdict.status == StepVerifier.Status.FAILED)
            org.ecangi.agent.iaaa.diag.Diagnostics.toolFailed(step.tool, output)
        if (verdict.status == StepVerifier.Status.UNCONFIRMED) {
            return if (interrupted(store, started, verdict.reason)) Outcome.UNKNOWN else Outcome.NOTHING
        }
        if (verdict.ok) {
            val last = started.next + 1 >= started.steps.size
            store.apply(id, if (verdict.status == StepVerifier.Status.PARTIAL) Event.GIVE_UP else
                if (last) Event.ALL_DONE else Event.STEP_DONE, verdict.reason, guard = { sameAttempt(it, started) }) {
                t ->
                t.copy(lease = null, next = t.next + 1, steps = t.steps.mapIndexed { i, s ->
                    if (i == t.next) s.copy(state = when { verdict.verified -> StepState.DONE
                            verdict.status == StepVerifier.Status.PARTIAL -> StepState.PARTIAL
                                else -> StepState.EXECUTED },
                        verified = if (verdict.verified) true else
                            if (verdict.status == StepVerifier.Status.PARTIAL) false else null, output =
                            ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT)) else s })
            } ?: return Outcome.NOTHING
            if (verdict.status == StepVerifier.Status.PARTIAL) {
                store.note(id, "partial result; remaining steps blocked") { it.copy(report = StepVerifier.report(it)) }
                return Outcome.FAILED
            }
            return if (last) finish(store, id) else Outcome.STEP_DONE
        }

        // For a step that changes something, a refusal is its end: a pause would have to call it "may have happened".
        val kind = if (ExecutionPolicy.consequential(step.tool)) RetryPolicy.classify(output)
            else RetryPolicy.classify(step.tool, output)
        // A step that changes something and failed for a reason other than the safety gate may still have acted
        // (a timeout after the server did it): never retried on its own — he is asked.
        if (ExecutionPolicy.consequential(step.tool) && kind != RetryPolicy.Kind.DENIED &&
            kind != RetryPolicy.Kind.STOPPED &&
            (kind == RetryPolicy.Kind.TRANSIENT || kind == RetryPolicy.Kind.RESOURCE ||
                output.startsWith("TOOL_FAILED"))) {
            return if (interrupted(store, started, verdict.reason)) Outcome.UNKNOWN else Outcome.NOTHING
        }
        val event = RetryPolicy.eventFor(kind, attempts)
        val failed = event == Event.GIVE_UP
        val settled = store.apply(id, event, verdict.reason, guard = { sameAttempt(it, started) }) { t ->
            t.copy(lease = null, retryAt = if (event == Event.TRANSIENT_ERROR) env.now +
                RetryPolicy.delayMillis(attempts, env.jitter) else null,
                steps = t.steps.mapIndexed { i, s -> if (i != t.next) s else if (failed)
                    s.copy(state = StepState.FAILED, verified = false, output =
                        ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT))
                    else s.copy(state = StepState.PENDING, output =
                        if (kind == RetryPolicy.Kind.RESOURCE || kind == RetryPolicy.Kind.BLOCKED)
                        ExecutionStore.clean(output, ExecutionStore.MAX_OUTPUT) else s.output) })   // what it waits for
        } ?: return Outcome.NOTHING
        if (settled.state == State.OUTCOME_UNKNOWN) return Outcome.UNKNOWN
        if (failed) store.note(id, "report") { it.copy(report = StepVerifier.report(it)) }
        return when (event) {
            Event.TRANSIENT_ERROR -> Outcome.RETRY_LATER
            Event.RESOURCE_MISSING -> Outcome.WAITING_RESOURCE
            Event.NEEDS_APPROVAL -> Outcome.WAITING_APPROVAL
            Event.PAUSE -> Outcome.PAUSED
            else -> Outcome.FAILED
        }
    }

    /** Record completed execution separately from a verified result; never imply proof for an opened app. */
    private fun finish(store: ExecutionStore, id: String, first: Event? = null): Outcome {
        if (first != null) store.apply(id, first) ?: return Outcome.NOTHING
        val t = store.get(id) ?: return Outcome.NOTHING
        val event = when {
            StepVerifier.allVerified(t) -> Event.VERIFIED
            StepVerifier.allDone(t) -> Event.FINISHED_UNVERIFIED
            else -> Event.VERIFY_FAILED
        }
        val note = when (event) {
            Event.VERIFIED -> "all steps verified"
            Event.FINISHED_UNVERIFIED -> "execution ended; some steps without independent proof"
            else -> "some steps not done"
        }
        store.apply(id, event, note, guard = { it == t }) {
            it.copy(report = StepVerifier.report(it))
        } ?: return Outcome.NOTHING
        return if (event == Event.VERIFY_FAILED) Outcome.FAILED else Outcome.COMPLETED
    }

    /** A step held longer than this by anyone is taken to be cut short (the app or worker died). */
    const val STALE_LEASE = 15 * 60_000L

    /**
     * After a restart: a task left RUNNING by a worker that no longer exists takes its step again. [alive] = the
     * lease of the caller itself (never its own); a lease held by someone else counts as dead only once stale.
     */
    fun recover(store: ExecutionStore, now: Long, alive: String? = null): Int = store.all().count { t ->
        val step = t.current
        if (t.state != State.RUNNING || step == null || (alive != null && t.lease == alive) ||
            now - (t.leaseAt ?: 0) in -STALE_LEASE until STALE_LEASE) false
        else interrupted(store, t, "the app was closed during this step")
    }

    private fun pauseForStop(store: ExecutionStore, id: String, started: ExecutionStore.Task? = null): Outcome {
        val paused = store.apply(id, Event.PAUSE, "STOPPED_BY_OWNER", guard = {
            started == null || sameAttempt(it, started)
        }) { it.copy(lease = null) }
        return when (paused?.state) {
            State.OUTCOME_UNKNOWN -> Outcome.UNKNOWN
            State.PAUSED -> Outcome.PAUSED
            else -> Outcome.NOTHING
        }
    }

    /** A step cut short: reading → taken again; changing something → OUTCOME_UNKNOWN (never repeated on its own). */
    private fun interrupted(store: ExecutionStore, started: ExecutionStore.Task, why: String): Boolean {
        val step = started.current ?: return false
        if (!ExecutionPolicy.consequential(step.tool))
            return store.apply(started.id, Event.LEASE_LOST, why, guard = { sameAttempt(it, started) }) {
                t -> t.copy(lease = null, steps = reset(t)) } != null
        val held = store.apply(started.id, Event.UNCERTAIN, why, guard = { sameAttempt(it, started) }) { t ->
            val revokePlan = ExecutionPolicy.levelOf(step.tool) == ExecutionPolicy.Level.REVERSIBLE
            t.copy(lease = null, approvedAt = if (revokePlan) null else t.approvedAt,
                approvedPlan = if (revokePlan) "" else t.approvedPlan, steps = t.steps.mapIndexed { i, s ->
                    if (i == t.next) s.copy(state = StepState.OUTCOME_UNKNOWN, approvedAt = null, approvedHash =
                        "") else s })
        } ?: return false
        store.note(started.id, "report", guard = { it == held }) { it.copy(report = StepVerifier.report(it)) }
        return true
    }

    /**
     * He checked the uncertain step: [happened] = it did (go on), else it did not (run it again, after a fresh
     * approval).
     */
    fun resolveUnknown(store: ExecutionStore, shown: ExecutionStore.Task, happened: Boolean): Boolean = store.apply(
        shown.id,
        if (happened) Event.OWNER_CONFIRMED_DONE else Event.OWNER_RETRY,
        if (happened) "he confirmed it happened" else "he asked to run it again",
        guard = { it == shown && it.current?.state == StepState.OUTCOME_UNKNOWN }) { t ->
        t.copy(next = if (happened) t.next + 1 else t.next,
            approvedAt = if (happened) t.approvedAt else null,
            approvedPlan = if (happened) t.approvedPlan else "",
            steps = t.steps.mapIndexed { i, s ->
                if (i != t.next) s else if (happened) s.copy(
                    state = StepState.EXECUTED, verified = null, ownerConfirmed = true)
                else s.copy(state = StepState.PENDING, approvedAt = null, approvedHash = "", ownerConfirmed = false)
            })
    } != null

    /** Manual result confirmation can only acknowledge the exact terminal report shown on the card. */
    fun confirmShownResult(store: ExecutionStore, shown: ExecutionStore.Task): Boolean =
        store.note(shown.id, "result confirmed by the owner", guard = {
            it == shown && it.state == State.COMPLETED && StepVerifier.allDone(it) && !StepVerifier.allVerified(it) &&
                !it.resultConfirmed
        }) { it.copy(resultConfirmed = true) } != null

    /**
     * He approved what he was shown: a reversible step approves the task's reversible steps (once per task); any
     * other step approves that step only — never more than the prompt said.
     */
    fun approve(store: ExecutionStore, id: String, now: Long, shown: ExecutionStore.Task? = null): Boolean =
        store.apply(id, Event.APPROVED, "approved by the owner",
            guard = { it.current != null && (shown == null || it == shown) }) { t ->
            val reversible = t.current?.let { ExecutionPolicy.levelOf(
                it.tool) == ExecutionPolicy.Level.REVERSIBLE } == true
            // Bound to what the owner saw: the reversible plan or this operation with these arguments.
            t.copy(approvedAt = if (reversible) now else t.approvedAt,
                approvedPlan = if (reversible) ExecutionPolicy.planHash(t) else t.approvedPlan,
                steps = t.steps.mapIndexed { i, s ->
                    if (i == t.next && !reversible) s.copy(approvedAt = now, approvedHash = ExecutionPolicy.stepHash(s),
                        approvedSteady = SteadyClock.stamp()) else s
                })
        } != null

    /** A decision on a stale or already-replaced card changes nothing in the durable store. */
    fun denyShown(store: ExecutionStore, shown: ExecutionStore.Task): Boolean =
        store.apply(shown.id, Event.DENIED, "refused by the owner", guard = { it == shown }) != null


}

private fun sameAttempt(current: ExecutionStore.Task, started: ExecutionStore.Task): Boolean =
    current.state == State.RUNNING && current.next == started.next &&
        current.lease == started.lease && current.leaseAt == started.leaseAt && current.current == started.current

private fun reset(t: ExecutionStore.Task) = t.steps.mapIndexed {
    i, s -> if (i == t.next && s.state == StepState.RUNNING) s.copy(state = StepState.PENDING) else s }

private fun level(tool: String) = when (ExecutionPolicy.levelOf(tool)) {
    ExecutionPolicy.Level.REVERSIBLE -> "one approval for this task"
    ExecutionPolicy.Level.PER_OPERATION -> "approval for this operation"
    else -> "not cleared"
}
