package org.ecangi.agent.iaaa

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import org.ecangi.agent.iaaa.research.BackgroundResearchJournal
import org.ecangi.agent.iaaa.research.ResearchBackgroundAuthority
import org.ecangi.agent.iaaa.research.ResearchTaskSpec
import java.io.File

/** Durable scheduling. An orphan lease is reclaimed only after WorkManager is inactive. */
class BackgroundTaskController(
    private val store: BackgroundTaskStore,
    private val scheduler: Scheduler,
    private val journalRoot: File? = null,
    /** What the owner allows now, for a research he asks to go on; null while his choices forbid it. */
    private val authority: (ResearchTaskSpec) -> String? = { it.policyToken }
) {
    interface Scheduler {
        fun enqueue(taskId: String, append: Boolean)
        fun cancel(taskId: String)
        fun isActive(taskId: String): Boolean
        /** Ends every task's work at once, also when the task list itself cannot be read. */
        fun cancelAll() = Unit
        fun hasResearchWork(taskId: String): Boolean = isActive(taskId)
        fun enqueueResearch(taskId: String): Boolean { enqueue(taskId, false); return hasResearchWork(taskId) }
    }
    constructor(context: Context) : this(
        BackgroundTaskStore(context.applicationContext.filesDir),
        AndroidScheduler(context.applicationContext),
        File(context.applicationContext.noBackupFilesDir, "background-research"),
        { ResearchBackgroundAuthority.ownerAllows(context.applicationContext) }
    )

    fun create(text: String): BackgroundTaskStore.Task = create(BackgroundTaskStore.plan(text))
    fun create(instructions: List<String>): BackgroundTaskStore.Task {
        val admitted = BackgroundTaskStop.admission()
        val task = BackgroundTaskStop.ifStill(admitted) { store.create(instructions) }
            ?: throw BackgroundTaskStop.Refused()
        // A Stop from here on ends the saved task, so the work below finds nothing to do.
        scheduler.enqueue(task.id, append = false)
        return task
    }

    internal val researchScheduling = ResearchTaskScheduling(store, scheduler, journalRoot, ::stop, authority)

    /** Persist cancellation before stopping WorkManager to reject late checkpoints. */
    fun stop(id: String): Boolean {
        val cancelled = store.cancel(id)
        if (cancelled) scheduler.cancel(id)
        return cancelled
    }

    fun resume(id: String): Boolean {
        val admitted = BackgroundTaskStop.admission() ?: return false
        val task = store.get(id) ?: return false
        val allowed = when (task.state) {
            BackgroundTaskStore.State.RUNNING -> !scheduler.isActive(id) && store.reclaimDeadLease(id, task.lease)
            BackgroundTaskStore.State.PAUSED -> researchScheduling.mayGoOn(task) && store.resume(id)
            BackgroundTaskStore.State.QUEUED -> !scheduler.isActive(id)
            else -> false
        }
        val enqueued = if (!allowed || store.get(id)?.state != BackgroundTaskStore.State.QUEUED) false
        else BackgroundTaskStop.ifStill(admitted) { true }?.let {
            if (task.research == null) { scheduler.enqueue(id, append = false); true }
            else scheduler.enqueueResearch(id)
        }
        if (enqueued == null) store.cancel(id)   // Stop came in between: it must not start by itself later
        return enqueued == true
    }

    /** Opening the app reconciles dead leases without replaying saved checkpoints. */
    fun recoverAbandoned(): List<BackgroundTaskStore.Task> {
        if (BackgroundTaskStop.admission() == null) BackgroundTaskStop.cancelAll(store, scheduler)
        store.resumable().forEach { task ->
            if ((task.state == BackgroundTaskStore.State.RUNNING ||
                    task.state == BackgroundTaskStore.State.QUEUED) &&
                !scheduler.isActive(task.id)) resume(task.id)
        }
        return store.resumable()
    }

    fun scheduleNext(id: String): Boolean {
        if (store.get(id)?.state != BackgroundTaskStore.State.QUEUED) return false
        scheduler.enqueue(id, append = true)
        return true
    }
    fun pending(): List<BackgroundTaskStore.Task> = store.resumable()
    fun all(): List<BackgroundTaskStore.Task> = store.list()
    fun get(id: String): BackgroundTaskStore.Task? = store.get(id)

    fun delete(id: String): Boolean {
        val task = store.get(id) ?: return false
        if (task.state != BackgroundTaskStore.State.COMPLETED) stop(id)
        scheduler.cancel(id)
        journalRoot?.parentFile?.let { org.ecangi.agent.iaaa.progress.WorkLog.erase(it, id) }
        // What it read goes with it: the sealed record of a research is of no use to anything else.
        if (journalRoot != null && task.research != null) BackgroundResearchJournal.erase(File(journalRoot, "$id.json"))
        return store.delete(id)
    }

    internal class AndroidScheduler(context: Context) : Scheduler {
        private val work = WorkManager.getInstance(context)
        private val waitSeconds = 10L
        private val store = BackgroundTaskStore(context.filesDir)
        private val notifier = BackgroundTaskNotifier(context)
        private fun key(taskId: String) = "ignacio-bg:$taskId"
        private fun request(taskId: String): androidx.work.OneTimeWorkRequest? {
            val task = store.get(taskId) ?: return null
            val stepId = task.steps.getOrNull(task.next)?.id ?: return null
            return OneTimeWorkRequestBuilder<BackgroundTaskWorker>()
                .setInputData(Data.Builder().putString(BackgroundTaskWorker.TASK_ID, taskId)
                    .putString(BackgroundTaskWorker.EXPECTED_STEP_ID, stepId).build())
                // Every step reads the web: without a connection it waits instead of failing.
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(key(taskId)).addTag(ALL).build()
        }

        override fun enqueue(taskId: String, append: Boolean) {
            val request = request(taskId) ?: return
            notifier.clearEnd(taskId)
            work.enqueueUniqueWork(key(taskId),
                if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
        }

        override fun hasResearchWork(taskId: String): Boolean = runCatching {
            work.getWorkInfosForUniqueWork(key(taskId)).get(waitSeconds, TimeUnit.SECONDS).any { !it.state.isFinished }
        }.getOrDefault(false)

        override fun enqueueResearch(taskId: String): Boolean = runCatching {
            val request = request(taskId) ?: return@runCatching false
            notifier.clearEnd(taskId)
            work.enqueueUniqueWork(key(taskId), ExistingWorkPolicy.KEEP, request).result.get(
                waitSeconds, TimeUnit.SECONDS)
            work.getWorkInfosForUniqueWork(key(taskId)).get(waitSeconds, TimeUnit.SECONDS)
                .any { it.id == request.id || !it.state.isFinished }
        }.getOrDefault(false)

        override fun cancel(taskId: String) {
            work.cancelUniqueWork(key(taskId))
            notifier.clearEnd(taskId)
        }
        override fun cancelAll() {
            work.cancelAllWorkByTag(ALL)
        }
        override fun isActive(taskId: String): Boolean = try {
            work.getWorkInfosForUniqueWork(key(taskId)).get(waitSeconds, TimeUnit.SECONDS)
                .any { !it.state.isFinished }
        } catch (_: Exception) {
            // Fail closed: uncertainty must never steal an active Worker's lease.
            true
        }
        private companion object { const val ALL = "ignacio-bg" }
    }
}
