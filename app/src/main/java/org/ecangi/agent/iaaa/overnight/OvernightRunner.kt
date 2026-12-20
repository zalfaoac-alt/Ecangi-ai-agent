package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.BackgroundTaskStore
import java.time.Instant
import java.time.ZoneId

/**
 * Decides the next overnight move from the saved plan and the night's conditions. Each call does one thing, so a run
 * stopped at any point loses nothing: steps are checkpointed by [BackgroundTaskStore], and a step cut short (phone
 * unplugged, Wi-Fi lost) keeps the overnight lease, which the next call reclaims. Only one overnight worker runs at a
 * time, so a task still marked running under that lease is never running elsewhere. A failed step is not retried:
 * the brief tells the owner why. Research only; nothing leaves the phone toward a person.
 */
class OvernightRunner(private val tasks: BackgroundTaskStore, private val store: OvernightStore) {
    data class Inputs(
        val now: Instant,
        val zone: ZoneId,
        val stopped: Boolean,
        val moduleEnabled: Boolean,
        val budgetReached: Boolean,
        val spendMicros: Long?,
    )

    sealed class Action {
        /** Run one step of [taskId]; [closeAt] is set when this step opened the night (schedule the closing run). */
        data class RunStep(val taskId: String, val closeAt: Instant?) : Action()
        data class Wait(val until: Instant, val reason: String) : Action()
        /** [resumeAt]: unfinished work continues at the next night's start; [briefReady]: a night was closed. */
        data class Finished(val reason: String, val resumeAt: Instant?, val briefReady: Boolean) : Action()
        object Idle : Action()
    }

    fun next(input: Inputs, lease: String): Action {
        val plan = store.snapshot()
        val open = open(plan)
        return when {
            open.isEmpty() && plan.night == null -> Action.Idle
            open.isEmpty() -> finish(input, ALL_DONE)
            else -> act(input, lease, plan, open)
        }
    }

    /** The closing run at the night's end: closes the night if one is still open. */
    fun close(input: Inputs): Action =
        if (store.snapshot().night == null) Action.Idle else finish(input, OvernightPolicy.WINDOW_CLOSED)

    private fun act(input: Inputs, lease: String, plan: OvernightStore.Snapshot, open: List<BackgroundTaskStore.Task>) =
        when (val decision = OvernightPolicy.decide(conditions(input, plan.night))) {
            is OvernightPolicy.Decision.End -> finish(input, decision.reason)
            is OvernightPolicy.Decision.Wait -> Action.Wait(decision.until, decision.reason)
            OvernightPolicy.Decision.Run -> start(input, lease, plan, open)
        }

    private fun start(input: Inputs, lease: String, plan: OvernightStore.Snapshot,
                      open: List<BackgroundTaskStore.Task>): Action {
        val task = open.firstOrNull { it.state == BackgroundTaskStore.State.QUEUED || it.lease == plan.lease }
            ?: return finish(input, NOTHING_RUNNABLE)
        if (task.state == BackgroundTaskStore.State.RUNNING) tasks.reclaimDeadLease(task.id, task.lease)
        val closeAt = if (plan.night == null) {
            store.beginNight(input.now.toEpochMilli(), input.spendMicros)
            OvernightPolicy.endOf(input.now, input.zone)
        } else {
            null
        }
        store.setLease(lease)
        return Action.RunStep(task.id, closeAt)
    }

    private fun finish(input: Inputs, reason: String): Action {
        val plan = store.snapshot()
        val night = plan.night
        val keep = open(plan).map { it.id }
        if (night != null) {
            val last = OvernightStore.Last(plan.queue, reason, night.startedAt, input.now.toEpochMilli(), night.steps,
                spent(night.spendAtStart, input.spendMicros))
            store.finish(last, keep)
        }
        val resumes = keep.isNotEmpty() && reason != OvernightPolicy.STOPPED && reason != OvernightPolicy.MODULE_OFF
        val resumeAt = if (resumes) OvernightPolicy.nextStartAfter(input.now, input.zone) else null
        return Action.Finished(reason, resumeAt, night != null)
    }

    private fun open(plan: OvernightStore.Snapshot): List<BackgroundTaskStore.Task> =
        plan.queue.mapNotNull { tasks.get(it) }.filter {
            it.state == BackgroundTaskStore.State.QUEUED || it.state == BackgroundTaskStore.State.RUNNING
        }

    private fun conditions(input: Inputs, night: OvernightStore.Night?) = OvernightPolicy.Conditions(
        input.now, input.zone, input.stopped, input.moduleEnabled, input.budgetReached,
        night?.let { Instant.ofEpochMilli(it.startedAt) }, night?.steps ?: 0,
    )

    companion object {
        const val ALL_DONE = "all_done"
        const val NOTHING_RUNNABLE = "nothing_runnable"

        /** Pure: tonight's metered cost; null when unknown (no reading, or the month rolled over in the night). */
        fun spent(atStart: Long?, now: Long?): Long? =
            if (atStart == null || now == null || now < atStart) null else now - atStart
    }
}
