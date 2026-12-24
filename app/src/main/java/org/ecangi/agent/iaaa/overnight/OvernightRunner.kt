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
    /** [spendMicros]: today's metered DeepSeek total, or null when a reply today had no price data. */
    data class Inputs(
        val now: Instant,
        val zone: ZoneId,
        val stopped: Boolean,
        val moduleEnabled: Boolean,
        val budgetReached: Boolean,
        val spendMicros: Long?,
        val providerId: String = org.ecangi.agent.iaaa.spend.SpendMeter.DEEPSEEK,
        val manual: Boolean = false,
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

    /**
     * The owner's Stop or switching overnight work off. Every waiting or running night task is cancelled durably,
     * so a step cut short is never reclaimed and a quick Stop then re-enable revives nothing; a late checkpoint is
     * refused by the task store. Idempotent: the Stop listener, the module switch and the worker may all call it.
     */
    fun stop(input: Inputs, reason: String): Action = finish(input, reason)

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
            store.beginNight(input.now.toEpochMilli(), input.spendMicros, input.providerId)
            OvernightPolicy.closeAt(input.now, input.zone, input.manual)
        } else {
            null
        }
        store.setLease(lease)
        return Action.RunStep(task.id, closeAt)
    }

    private fun finish(input: Inputs, reason: String): Action {
        val plan = store.snapshot()
        val night = plan.night
        val halted = reason == OvernightPolicy.STOPPED || reason == OvernightPolicy.MODULE_OFF
        val open = open(plan)
        val awaitingOwner = plan.queue.mapNotNull(tasks::get).filter {
            it.state == BackgroundTaskStore.State.PAUSED && OvernightAuthorization.needsReauthorization(it.errorCode)
        }
        if (halted) (open + awaitingOwner).forEach { tasks.cancel(it.id) }
        val keep = if (halted) emptyList() else (open + awaitingOwner).map { it.id }
        if (night != null || (halted && (open + awaitingOwner).isNotEmpty())) {
            val startedAt = night?.startedAt ?: input.now.toEpochMilli()
            val last = OvernightStore.Last(plan.queue, reason, startedAt, input.now.toEpochMilli(), night?.steps ?: 0,
                cost(night, input),
                night?.provider ?: input.providerId)
            store.finish(last, keep)
        }
        val resumeAt = if (!halted && open.isNotEmpty()) OvernightPolicy.nextStartAfter(input.now, input.zone) else null
        return Action.Finished(reason, resumeAt, night != null)
    }

    /** Two different meters are never subtracted from each other: the cost is then unknown. */
    private fun cost(night: OvernightStore.Night?, input: Inputs): Long? =
        night?.takeIf { it.provider == input.providerId }?.let { spent(it.spendAtStart, input.spendMicros) }

    private fun open(plan: OvernightStore.Snapshot): List<BackgroundTaskStore.Task> =
        plan.queue.mapNotNull { tasks.get(it) }.filter {
            it.state == BackgroundTaskStore.State.QUEUED || it.state == BackgroundTaskStore.State.RUNNING
        }

    private fun conditions(input: Inputs, night: OvernightStore.Night?) = OvernightPolicy.Conditions(
        input.now, input.zone, input.stopped, input.moduleEnabled, input.budgetReached,
        night?.let { Instant.ofEpochMilli(it.startedAt) }, night?.steps ?: 0, input.providerId, input.manual,
    )

    companion object {
        const val ALL_DONE = "all_done"
        const val NOTHING_RUNNABLE = "nothing_runnable"

        /**
         * Pure: the night's estimated DeepSeek cost, from the meter's day totals (token counts at DeepSeek's published
         * prices, not a bill). null when unknown: no reading, a reply without price data, or the day rolled over.
         */
        fun spent(atStart: Long?, now: Long?): Long? =
            if (atStart == null || now == null || now < atStart) null else now - atStart
    }
}
