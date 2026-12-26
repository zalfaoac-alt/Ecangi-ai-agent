package org.ecangi.agent.iaaa.actions

import android.content.Context
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.actions.ActionUndo.Outcome
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.overnight.OvernightModule
import org.ecangi.agent.iaaa.overnight.OvernightStore
import org.ecangi.agent.iaaa.schedule.ReminderActions
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

/** One way back for each kind of action, through the same stores that did it. Each one reads its result again. */
internal object UndoWays {
    fun forApp(context: Context): ActionUndo {
        val app = context.applicationContext
        val turn = { id: String, on: Boolean -> ReminderActions.turn(app, id, on) }
        val memory = { MemoryProvider.getOrInit { File(app.filesDir, "sovereign_memory.json") } }
        return ActionUndo(ActionLog.current, mapOf(
            "remind_at" to { ids -> unschedule(ScheduledWorker.store(app), ids.first(), turn) },
            "schedule_daily" to { ids -> unschedule(ScheduledWorker.store(app), ids.first(), turn) },
            "cancel_schedule" to { ids -> reschedule(ScheduledWorker.store(app), ids.first(), turn) },
            "remember" to { ids -> unremember(memory(), ids.first(), ids.drop(1)) },
            "forget" to { ids -> remindAgain(memory(), ids) },
            "overnight_add" to { ids -> unqueue(OvernightModule.tasks(app), OvernightModule.store(app), ids.first()) },
            "task_start" to { ids -> withdraw(ExecutionTasks.store(app), ids.first()) }))
    }

    private fun ahead(e: ScheduleStore.Entry) =
        ScheduledWorker.alarmInstant(e, LocalDateTime.now(), ZoneId.systemDefault())?.isAfter(Instant.now()) == true

    /** One that is late but has not rung yet is still switched off; one that rang is off already. */
    fun unschedule(store: ScheduleStore, id: String, turn: (String, Boolean) -> Unit): Outcome {
        if (store.get(id)?.runnable != true) return Outcome.TOO_LATE
        turn(id, false)
        return proven(store.get(id)?.enabled == false)
    }

    /** Back on only when it still has a time to come: a reminder whose hour passed would never ring. */
    fun reschedule(store: ScheduleStore, id: String, turn: (String, Boolean) -> Unit): Outcome {
        val entry = store.get(id)
        if (entry == null || entry.enabled || !ahead(entry.copy(enabled = true))) return Outcome.TOO_LATE
        turn(id, true)
        return proven(store.get(id)?.let(::ahead) == true)
    }

    /** The new value goes to the trash and what it had replaced comes back. */
    suspend fun unremember(memory: SovereignMemory, id: String, replaced: List<String>): Outcome {
        if (!memory.forget(id)) return Outcome.TOO_LATE
        replaced.forEach { memory.restore(it) }
        val active = memory.recallAll().map { it.id }
        return proven(id !in active && active.containsAll(replaced))
    }

    /** Never two values for one name: when he saved it anew since, the old one stays in the trash. */
    suspend fun remindAgain(memory: SovereignMemory, ids: List<String>): Outcome {
        val back = memory.trashed().filter { it.id in ids }
        val names = memory.recallAll().map { it.key }.toSet()
        if (back.size != ids.size || back.any { it.key in names }) return Outcome.TOO_LATE
        ids.forEach { memory.restore(it) }
        return proven(memory.recallAll().map { it.id }.containsAll(ids))
    }

    fun unqueue(tasks: BackgroundTaskStore, store: OvernightStore, id: String): Outcome {
        val task = tasks.get(id)
        if (task?.state != BackgroundTaskStore.State.QUEUED || !store.remove(id)) return Outcome.TOO_LATE
        tasks.cancel(id)
        return proven(id !in store.snapshot().queue && tasks.get(id)?.state == BackgroundTaskStore.State.CANCELLED)
    }

    /** Only while no step began: what a step did is not taken back by cancelling the task. */
    fun withdraw(store: ExecutionStore, id: String): Outcome {
        store.apply(id, TaskMachine.Event.CANCEL, "taken back by the owner", guard = ::unstarted) ?: return Outcome.TOO_LATE
        return proven(store.get(id)?.state == TaskMachine.State.CANCELLED)
    }

    private fun unstarted(task: ExecutionStore.Task) = task.lease == null &&
        (task.state == TaskMachine.State.WAITING_FOR_APPROVAL || task.state == TaskMachine.State.QUEUED) &&
        task.steps.all { it.state == ExecutionStore.StepState.PENDING }

    private fun proven(seen: Boolean) = if (seen) Outcome.UNDONE else Outcome.FAILED
}
