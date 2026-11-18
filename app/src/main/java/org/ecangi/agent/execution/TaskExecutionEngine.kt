package org.ecangi.agent.execution

import android.content.Context
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.ForegroundInfo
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
            // Media indexing can exceed WorkManager's ordinary execution window.
            // Android 14+ requires a declared foreground-service type.
            try {
                setForeground(ongoingScanNotification())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("IgnacioMediaWorker", "Foreground promotion unavailable; WorkManager limits remain", e)
            }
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
    private fun ongoingScanNotification(): ForegroundInfo {
        val channel = "ignacio_long_running_media"
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel,
            "Ignacio file analysis", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(applicationContext, channel)
            .setContentTitle("Ignacio is scanning authorized photos")
            .setContentText("Read-only analysis; no files will be deleted")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ForegroundInfo(7012, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(7012, notification)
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
