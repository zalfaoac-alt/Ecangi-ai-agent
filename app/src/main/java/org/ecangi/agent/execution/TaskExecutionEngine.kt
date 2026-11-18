package org.ecangi.agent.execution

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.ecangi.agent.media.MediaDuplicateEngine
import java.util.UUID

/**
 * WorkManager-backed execution for a real MediaStore scan.
 * No network, deletion, messaging, payments, or accessibility actions.
 * System scheduling and permission restrictions still apply.
 */
class TaskExecutionWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = inputData.getString(KEY_KIND)
        if (kind != TaskKind.SCAN_DUPLICATE_IMAGES.name) return Result.failure(
            Data.Builder().putString(KEY_ERROR, "Unsupported task").build())
        return try {
            val report = MediaDuplicateEngine(applicationContext).scan { done, total ->
                // WorkManager progress is suspend; publish periodic progress from worker below.
                if (done == total) {
                    // Completion is conveyed through Result.success().
                }
            }
            Result.success(Data.Builder()
                .putInt(KEY_INDEXED, report.indexed)
                .putInt(KEY_HASHED, report.hashed)
                .putInt(KEY_UNREADABLE, report.unreadable)
                .putInt(KEY_GROUPS, report.groups.size)
                .putInt(KEY_DUPLICATES, report.duplicateFiles)
                .putLong(KEY_REDUNDANT_BYTES, report.redundantBytes)
                .build())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Result.failure(Data.Builder().putString(KEY_ERROR, "Media permission missing").build())
        } catch (e: Exception) {
            Result.failure(Data.Builder().putString(KEY_ERROR, e.javaClass.simpleName).build())
        }
    }
    companion object {
        const val KEY_KIND = "task_kind"
        const val KEY_ERROR = "error"
        const val KEY_INDEXED = "indexed"
        const val KEY_HASHED = "hashed"
        const val KEY_UNREADABLE = "unreadable"
        const val KEY_GROUPS = "groups"
        const val KEY_DUPLICATES = "duplicates"
        const val KEY_REDUNDANT_BYTES = "redundant_bytes"
    }
}

class TaskExecutionEngine(private val context: Context) {
    fun enqueue(command: String): UUID? {
        val plan = TaskCommandPlanner.plan(command) ?: return null
        check(!plan.requiresApproval) { "Sensitive actions require explicit approval" }
        val request = OneTimeWorkRequestBuilder<TaskExecutionWorker>()
            .setInputData(Data.Builder().putString(TaskExecutionWorker.KEY_KIND, plan.kind.name).build())
            .addTag("ignacio_task")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "ignacio_${plan.kind.name}", ExistingWorkPolicy.REPLACE, request)
        return request.id
    }
    fun cancel(id: UUID) = WorkManager.getInstance(context).cancelWorkById(id)
}
