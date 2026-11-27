package org.ecangi.agent.iaaa.execution

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/**
 * Runs long tasks with nobody watching (WorkManager survives the app being closed and the phone restarting).
 * One unique worker at a time, so a task left RUNNING is one whose worker died: its step is taken again.
 * A bounded number of steps per run; then it schedules itself for the next due task and tells the owner what
 * needs him or what finished.
 */
class ExecutionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val MAX_STEPS_PER_RUN = 25
        /** Pure: tasks this run should try now. */
        fun due(tasks: List<ExecutionStore.Task>, now: Long) = tasks.filter {
            it.state == State.QUEUED || it.state == State.VERIFYING || it.state == State.WAITING_FOR_RESOURCE ||
                (it.state == State.RETRYING && (it.retryAt ?: 0) <= now)
        }
    }

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = ExecutionTasks.store(ctx)
        TaskRunner.recover(store)
        // The network constraint brought us here: tasks waiting for it go back in line.
        store.all().filter { it.state == State.WAITING_FOR_RESOURCE }.forEach { store.apply(it.id, TaskMachine.Event.RESOURCE_BACK, "network back") }
        var budget = MAX_STEPS_PER_RUN
        while (budget-- > 0) {
            val task = due(store.all(), System.currentTimeMillis()).firstOrNull() ?: break
            val env = TaskRunner.Env(attended = false, stopped = ScreenPolicy.stopped, now = System.currentTimeMillis(), jitter = Math.random())
            val out = TaskRunner.advance(store, task.id, id.toString(), env, ExecutionTools.executor(ctx, task, attended = false))
            if (out == TaskRunner.Outcome.NOTHING) break
            if (out != TaskRunner.Outcome.STEP_DONE && out != TaskRunner.Outcome.RETRY_LATER)
                store.get(task.id)?.let { ExecutionTasks.notify(ctx, it) }
        }
        ExecutionTasks.schedule(ctx)
        return Result.success()
    }
}
