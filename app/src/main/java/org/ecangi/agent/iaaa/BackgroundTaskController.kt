package org.ecangi.agent.iaaa

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Durable scheduling. An orphan lease is reclaimed only after WorkManager is inactive. */
class BackgroundTaskController(
    private val store: BackgroundTaskStore,
    private val scheduler: Scheduler
) {
    interface Scheduler {
        fun enqueue(taskId: String, append: Boolean)
        fun cancel(taskId: String)
        fun isActive(taskId: String): Boolean
        /** Ends every task's work at once, also when the task list itself cannot be read. */
        fun cancelAll() = Unit
    }
    constructor(context: Context) : this(
        BackgroundTaskStore(context.applicationContext.filesDir),
        AndroidScheduler(context.applicationContext)
    )

    fun create(text: String): BackgroundTaskStore.Task = create(BackgroundTaskStore.plan(text))
    fun create(instructions: List<String>): BackgroundTaskStore.Task {
        val admitted = BackgroundTaskStop.admission()
        return checkNotNull(BackgroundTaskStop.ifStill(admitted) {
            store.create(instructions).also { scheduler.enqueue(it.id, append = false) }
        }) { BackgroundTaskStop.REFUSED }
    }

    /** Persist cancellation before stopping WorkManager to reject late checkpoints. */
    fun stop(id: String): Boolean {
        val cancelled = store.cancel(id)
        if (cancelled) scheduler.cancel(id)
        return cancelled
    }

    fun resume(id: String): Boolean {
        val admitted = BackgroundTaskStop.admission() ?: return false
        val task = store.get(id) ?: return false
        when (task.state) {
            BackgroundTaskStore.State.RUNNING -> {
                if (scheduler.isActive(id)) return false
                if (!store.reclaimDeadLease(id, task.lease)) return false
            }
            BackgroundTaskStore.State.PAUSED -> if (!store.resume(id)) return false
            BackgroundTaskStore.State.QUEUED -> if (scheduler.isActive(id)) return false
            else -> return false
        }
        val enqueued = BackgroundTaskStop.ifStill(admitted) {
            (store.get(id)?.state == BackgroundTaskStore.State.QUEUED).also {
                if (it) scheduler.enqueue(id, append = false)
            }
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
        return store.delete(id)
    }

    internal class AndroidScheduler(context: Context) : Scheduler {
        private val work = WorkManager.getInstance(context)
        private val store = BackgroundTaskStore(context.filesDir)
        private fun key(taskId: String) = "ignacio-bg:$taskId"
        override fun enqueue(taskId: String, append: Boolean) {
            val task = store.get(taskId) ?: return
            val stepId = task.steps.getOrNull(task.next)?.id ?: return
            val request = OneTimeWorkRequestBuilder<BackgroundTaskWorker>()
                .setInputData(Data.Builder().putString(BackgroundTaskWorker.TASK_ID, taskId)
                    .putString(BackgroundTaskWorker.EXPECTED_STEP_ID, stepId).build())
                .addTag(key(taskId)).addTag(ALL).build()
            work.enqueueUniqueWork(key(taskId),
                if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE,
                request)
        }
        override fun cancel(taskId: String) {
            work.cancelUniqueWork(key(taskId))
        }
        override fun cancelAll() {
            work.cancelAllWorkByTag(ALL)
        }
        override fun isActive(taskId: String): Boolean = try {
            work.getWorkInfosForUniqueWork(key(taskId)).get(10, TimeUnit.SECONDS)
                .any { !it.state.isFinished }
        } catch (_: Exception) {
            // Fail closed: uncertainty must never steal an active Worker's lease.
            true
        }
        private companion object { const val ALL = "ignacio-bg" }
    }
}
