package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.BackgroundTaskStore

/**
 * Corrective register B01 / F01 / F02 / F07 — one meaning for "where a task is", shared by the three engines that run
 * tasks: the phone task machine (TaskMachine), the background research tasks (BackgroundTaskStore) and the voice
 * task broker (LiveTaskBroker, by its state name). Each engine keeps its own storage and its own detailed states,
 * but every one of them maps onto these phases, so the same word never means two things.
 */
enum class TaskPhase(val terminal: Boolean) {
    /** Accepted and saved; nothing has run yet. */ REGISTERED(false),
    /** Stopped until the owner acts (approval, resume, a decision on an uncertain step). */ WAITING_OWNER(false),
    /** A step is running, waiting for a resource, or due for a retry. */ RUNNING(false),
    /** All steps ran; the whole result is being checked. */ VERIFYING(false),
    /** Finished and the result was checked (or the owner accepted it). */ GOAL_DONE(true),
    /** Stopped for good with an honest failure. */ FAILED(true),
    /** Cancelled by the owner. Nothing already done is undone. */ CANCELLED(true);
}

object TaskLifecycle {
    fun ofPhone(state: TaskMachine.State): TaskPhase = when (state) {
        TaskMachine.State.CREATED, TaskMachine.State.PLANNED -> TaskPhase.REGISTERED
        TaskMachine.State.WAITING_FOR_APPROVAL, TaskMachine.State.PAUSED, TaskMachine.State.OUTCOME_UNKNOWN,
        TaskMachine.State.AWAITING_CONFIRMATION -> TaskPhase.WAITING_OWNER
        TaskMachine.State.QUEUED, TaskMachine.State.RUNNING, TaskMachine.State.WAITING_FOR_RESOURCE, TaskMachine.State.RETRYING -> TaskPhase.RUNNING
        TaskMachine.State.VERIFYING -> TaskPhase.VERIFYING
        TaskMachine.State.COMPLETED -> TaskPhase.GOAL_DONE
        TaskMachine.State.FAILED -> TaskPhase.FAILED
        TaskMachine.State.CANCELLED -> TaskPhase.CANCELLED
    }

    fun ofBackground(state: BackgroundTaskStore.State): TaskPhase = when (state) {
        BackgroundTaskStore.State.QUEUED -> TaskPhase.REGISTERED
        BackgroundTaskStore.State.PAUSED -> TaskPhase.WAITING_OWNER
        BackgroundTaskStore.State.RUNNING -> TaskPhase.RUNNING
        BackgroundTaskStore.State.COMPLETED -> TaskPhase.GOAL_DONE
        BackgroundTaskStore.State.CANCELLED -> TaskPhase.CANCELLED
    }

    /** Voice broker states, by name (its enum is private to LiveTaskBroker). Unknown names are refused, never guessed. */
    fun ofVoice(name: String): TaskPhase = when (name) {
        "QUEUED" -> TaskPhase.REGISTERED
        "RUNNING", "CANCELLING" -> TaskPhase.RUNNING
        "COMPLETED" -> TaskPhase.GOAL_DONE
        "FAILED", "TIMED_OUT" -> TaskPhase.FAILED
        "CANCELLED" -> TaskPhase.CANCELLED
        else -> throw IllegalArgumentException("unknown voice task state: $name")
    }

    /** The phase a result is shown as to the owner; "done" needs the result checked or accepted by him. */
    fun isDone(phase: TaskPhase, verified: Boolean, ownerAccepted: Boolean): Boolean =
        phase == TaskPhase.GOAL_DONE && (verified || ownerAccepted)
}
