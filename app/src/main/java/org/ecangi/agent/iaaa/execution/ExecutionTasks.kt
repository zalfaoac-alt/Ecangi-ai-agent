package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.cleanv2.tr
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import java.io.File
import java.util.concurrent.TimeUnit

/** The app side of long tasks: where they are stored, when the worker runs next, and what the owner is told. */
object ExecutionTasks {
    /** The run itself: at once, one after the other. */
    const val WORK = "eagle-execution-run"
    /** The one next look at the tasks. A newer look takes the place of the older one, so waiting looks never pile up. */
    const val LOOK = "eagle-execution-look"
    /** Input of a request that only looks whether it is time to run. */
    internal const val ONLY_LOOK = "only_look"
    const val RESOURCE_WAIT = 15 * 60_000L
    private const val GOAL_SHOWN = 60

    fun goals(context: Context): GoalStore {
        DeviceKey.init(context)
        return GoalStore(File(context.filesDir, "execution/goals.json").also { it.parentFile?.mkdirs() })
    }

    fun store(context: Context): ExecutionStore {
        DeviceKey.init(context); SteadyClock.init(context)
        return ExecutionStore(File(context.filesDir, "execution/tasks.json").also { it.parentFile?.mkdirs() })
    }

    /** Pure: when the worker should wake next (null = nothing to do on its own) and whether it needs the network. */
    data class Wake(val delayMillis: Long, val network: Boolean)
    fun nextWake(tasks: List<ExecutionStore.Task>, now: Long): Wake? {
        // Running leases and deadlines remain independent wake sources.
        val stale = tasks.filter { it.state == State.RUNNING }.map {
            ((it.leaseAt ?: 0) + TaskRunner.STALE_LEASE - now).coerceIn(0, 2 * TaskRunner.STALE_LEASE)
        }.minOrNull()
        val live = tasks.filter { canWake(it.state) && TaskOrder.ready(it, tasks) }
        val deadline = tasks.mapNotNull { deadlineDelay(it, now) }.minOrNull()
        return when {
            live.isEmpty() -> listOfNotNull(stale, deadline).minOrNull()?.let { Wake(it, false) }
            live.any { it.state == State.QUEUED || it.state == State.VERIFYING } -> Wake(0, false)
            else -> waitingWake(live, now, stale, deadline)
        }
    }

    private fun canWake(state: State): Boolean = when (state) {
        State.QUEUED, State.RETRYING, State.WAITING_FOR_RESOURCE, State.VERIFYING -> true
        else -> false
    }

    private fun deadlineDelay(task: ExecutionStore.Task, now: Long): Long? =
        task.deadline?.takeIf { !task.state.terminal && it > now }?.minus(now)

    private fun waitingWake(live: List<ExecutionStore.Task>, now: Long, stale: Long?, deadline: Long?): Wake {
        val retry = live.mapNotNull {
            if (it.state == State.RETRYING) ((it.retryAt ?: now) - now).coerceAtLeast(0) else null
        }.minOrNull()
        // A missing resource is looked at again when the network is there, not in a tight loop.
        val resource = if (live.any { it.state == State.WAITING_FOR_RESOURCE }) RESOURCE_WAIT else null
        val delay = listOfNotNull(retry, resource, stale, deadline).min()
        return Wake(delay, resource != null && resource < minOf(retry ?: Long.MAX_VALUE, stale ?: Long.MAX_VALUE, deadline ?: Long.MAX_VALUE))
    }

    /** The worker could not read the task file: look again in a quarter of an hour, changing nothing. */
    fun scheduleLater(context: Context) = enqueue(context, Wake(RESOURCE_WAIT, false))

    /** [minDelay] > 0 when the last run could not move anything: never re-run at once in a loop. */
    fun schedule(context: Context, minDelay: Long = 0) {
        val wake = runCatching { nextWake(store(context).all(), System.currentTimeMillis()) }.getOrElse { Wake(RESOURCE_WAIT, false) } ?: return
        enqueue(context, wake.copy(delayMillis = maxOf(wake.delayMillis, minDelay)))
    }

    private fun enqueue(context: Context, wake: Wake) {
        if (wake.delayMillis <= 0 && !wake.network) return run(context)
        val request = OneTimeWorkRequestBuilder<ExecutionWorker>().addTag(ExecutionModule.TAG)
            .setInputData(workDataOf(ONLY_LOOK to true)).setInitialDelay(wake.delayMillis, TimeUnit.MILLISECONDS)
            .apply { if (wake.network) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()) }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(LOOK, ExistingWorkPolicy.REPLACE, request)
    }

    /** After the run that may be going on, never beside it. */
    internal fun run(context: Context) {
        val request = OneTimeWorkRequestBuilder<ExecutionWorker>().addTag(ExecutionModule.TAG).build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    private fun because(t: ExecutionStore.Task) = TaskBlocker.of(t)?.let { " " + tr("السبب: %s", it.words()) }.orEmpty()

    /** Pure: the line he sees for a task that needs him or has finished (null = nothing to tell). */
    fun message(t: ExecutionStore.Task): String? {
        val goal = t.goal.take(GOAL_SHOWN)
        val step = t.current?.title.orEmpty()
        return when (t.state) {
            State.WAITING_FOR_APPROVAL -> tr("مهمة «%s» تنتظر موافقتك: %s", goal, step)
            State.COMPLETED -> if (StepVerifier.allVerified(t)) tr("انتهت مهمة «%s» وتم التحقق من كل خطواتها.", goal)
                else tr("انتهت مهمة «%s»؛ بعض خطواتها تمّت دون تحقق مستقل (التفاصيل في التطبيق).", goal)
            State.FAILED -> tr("توقفت مهمة «%s»: %s من %s خطوات تمّت. افتح إيجل لترى السبب.", goal, t.steps.count {
                it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED }, t.steps.size) + because(t)
            State.CANCELLED -> if (t.goalId.isBlank() || t.dependsOn.isEmpty()) null
                else tr("مهمة «%s» لم تبدأ لأن مهمة قبلها في الهدف نفسه لم تكتمل. اطلب من إيجل خطة جديدة للهدف.", goal)
            State.PAUSED -> TaskBlocker.of(t)?.let { tr("مهمة «%s» تنتظرك: %s بعدها اضغط «استئناف».", goal, it.words()) }
                ?: tr("مهمة «%s» متوقفة (Stop).", goal)
            State.OUTCOME_UNKNOWN ->
                tr("مهمة «%s»: انقطعت خطوة «%s» أثناء تنفيذها. لن أعيدها وحدي — افتح إيجل وقل لي إن حصلت.", goal, step)
            else -> null
        }
    }
}
