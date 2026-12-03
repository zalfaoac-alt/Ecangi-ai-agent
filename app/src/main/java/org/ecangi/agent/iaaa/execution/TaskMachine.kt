package org.ecangi.agent.iaaa.execution

/**
 * Part 2 §2 (autonomous execution): the one place that says how a long task may move between states.
 * Every change goes through [next]; an event that does not fit the current state is refused (and logged by the
 * store), so a task can never jump from "waiting for his approval" to "running" or come back from "cancelled".
 */
object TaskMachine {
    enum class State {
        CREATED, PLANNED, WAITING_FOR_APPROVAL, QUEUED, RUNNING, WAITING_FOR_RESOURCE, RETRYING,
        PAUSED, VERIFYING, COMPLETED, FAILED, CANCELLED,
        /** All steps ran but some have no independent proof: complete only when he accepts the result (B03). */
        AWAITING_CONFIRMATION,
        /** A step that changes something was cut off mid-way: whether it happened is unknown. Never repeated on its own. */
        OUTCOME_UNKNOWN;
        val terminal get() = this == COMPLETED || this == FAILED || this == CANCELLED
    }

    enum class Event {
        /** The plan was checked and saved. */ PLAN_READY,
        /** A step (or the whole task) needs the owner's approval before it runs. */ NEEDS_APPROVAL,
        /** He approved. */ APPROVED,
        /** He refused: the task stops, nothing more runs. */ DENIED,
        /** Nothing needs approval: put it in line. */ QUEUE,
        /** A worker took the next step. */ START,
        /** A step finished and more remain. */ STEP_DONE,
        /** The last step finished: check the whole result. */ ALL_DONE,
        /** The final check passed. */ VERIFIED,
        /** The final check failed. */ VERIFY_FAILED,
        /** Every step ran, some without proof: he decides (B03). */ VERIFY_UNPROVEN,
        /** He accepted the result that has no independent proof. */ ACCEPTED_BY_OWNER,
        /** A passing failure (network blip, rate limit): try again later. */ TRANSIENT_ERROR,
        /** A retry is due. */ RETRY_DUE,
        /** No network / battery saver / service off: wait. */ RESOURCE_MISSING,
        /** The resource is back. */ RESOURCE_BACK,
        /** Retries used up or a permanent error. */ GIVE_UP,
        /** The worker died mid-step (phone restarted, app killed): the step is taken again. */ LEASE_LOST,
        /** The owner paused (or pressed Stop). */ PAUSE,
        /** A running read was interrupted, without losing its checkpoint. */ PAUSE_READING,
        /** He resumed. */ RESUME,
        /** He cancelled. */ CANCEL,
        /** A consequential step was interrupted after it may have acted. */ UNCERTAIN,
        /** He checked: the uncertain step did happen — go on with the next one. */ OWNER_CONFIRMED_DONE,
        /** He checked: it did not happen — run it again (after his approval again). */ OWNER_RETRY
    }

    private val S = State.values().filterNot { it.terminal }
    private val table: Map<Pair<State, Event>, State> = buildMap {
        put(State.CREATED to Event.PLAN_READY, State.PLANNED)
        listOf(State.PLANNED, State.QUEUED, State.RUNNING).forEach { put(it to Event.NEEDS_APPROVAL, State.WAITING_FOR_APPROVAL) }
        put(State.WAITING_FOR_APPROVAL to Event.APPROVED, State.QUEUED)
        put(State.WAITING_FOR_APPROVAL to Event.DENIED, State.CANCELLED)
        put(State.PLANNED to Event.QUEUE, State.QUEUED)
        put(State.QUEUED to Event.START, State.RUNNING)
        put(State.RUNNING to Event.STEP_DONE, State.QUEUED)
        put(State.RUNNING to Event.ALL_DONE, State.VERIFYING)
        put(State.QUEUED to Event.ALL_DONE, State.VERIFYING)   // resumed after a pause during the final check
        put(State.VERIFYING to Event.VERIFIED, State.COMPLETED)
        put(State.VERIFYING to Event.VERIFY_FAILED, State.FAILED)
        put(State.VERIFYING to Event.VERIFY_UNPROVEN, State.AWAITING_CONFIRMATION)
        put(State.AWAITING_CONFIRMATION to Event.ACCEPTED_BY_OWNER, State.COMPLETED)
        put(State.RUNNING to Event.TRANSIENT_ERROR, State.RETRYING)
        put(State.RETRYING to Event.RETRY_DUE, State.QUEUED)
        listOf(State.QUEUED, State.RUNNING, State.RETRYING).forEach { put(it to Event.RESOURCE_MISSING, State.WAITING_FOR_RESOURCE) }
        put(State.WAITING_FOR_RESOURCE to Event.RESOURCE_BACK, State.QUEUED)
        listOf(State.RUNNING, State.RETRYING, State.VERIFYING).forEach { put(it to Event.GIVE_UP, State.FAILED) }
        put(State.RUNNING to Event.LEASE_LOST, State.QUEUED)
        put(State.VERIFYING to Event.LEASE_LOST, State.VERIFYING)
        // Waiting for his answer is not paused: a resume must never skip the approval.
        listOf(State.PLANNED, State.QUEUED, State.RETRYING, State.WAITING_FOR_RESOURCE, State.VERIFYING)
            .forEach { put(it to Event.PAUSE, State.PAUSED) }
        put(State.RUNNING to Event.PAUSE_READING, State.PAUSED)
        put(State.PAUSED to Event.RESUME, State.QUEUED)
        put(State.RUNNING to Event.UNCERTAIN, State.OUTCOME_UNKNOWN)
        put(State.OUTCOME_UNKNOWN to Event.OWNER_CONFIRMED_DONE, State.QUEUED)
        put(State.OUTCOME_UNKNOWN to Event.OWNER_RETRY, State.QUEUED)
        S.forEach { put(it to Event.CANCEL, State.CANCELLED) }
    }

    /** The state after [event], or null when the event is not allowed in [from]. */
    fun next(from: State, event: Event): State? = table[from to event]

    /** States in which a worker may take the next step. */
    fun runnable(s: State) = s == State.QUEUED

    /** States that should be picked up again after the phone restarts. */
    fun resumeAfterRestart(s: State) = s == State.QUEUED || s == State.RUNNING || s == State.RETRYING ||
        s == State.WAITING_FOR_RESOURCE || s == State.VERIFYING
}
