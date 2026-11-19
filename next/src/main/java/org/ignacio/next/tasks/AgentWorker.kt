package org.ignacio.next.tasks

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.ignacio.next.IgnacioApp
import org.ignacio.next.MainActivity
import org.ignacio.next.core.TaskStatus

/**
 * Durable background cloud research only.
 * If a worker died after issuing a paid POST, it must never auto-replay it.
 */
class AgentWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString("taskId") ?: return Result.failure()
        val app = applicationContext as IgnacioApp
        val store = app.repository
        val task = store.snapshot().tasks.firstOrNull { it.id == taskId }
            ?: return Result.failure()
        if (task.state == TaskStatus.COMPLETED) return Result.success()
        if (task.state == TaskStatus.RUNNING) {
            store.updateTask(task.id, TaskStatus.FAILED,
                "Prior work was interrupted. Paid request outcome is unknown. " +
                    "No automatic replay was attempted.")
            notifyOwner(applicationContext, taskId, failed = true)
            return Result.success()
        }
        if (task.state != TaskStatus.QUEUED) return Result.success()
        app.engine.execute(task)
        val failed = store.snapshot().tasks.firstOrNull { it.id == taskId }
            ?.state != TaskStatus.COMPLETED
        notifyOwner(applicationContext, taskId, failed)
        return Result.success() // no automatic paid retries
    }

    private fun notifyOwner(context: Context, id: String, failed: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return
        val channelId = "ignacio_next_task_updates"
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channelId,
            "Ignacio task outcomes", NotificationManager.IMPORTANCE_DEFAULT))
        val launch = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("Ignacio Next")
            .setContentText(if (failed)
                "Task stopped; open Ignacio to review."
            else "Background task completed; open Ignacio for the result.")
            .setContentIntent(launch).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true).build()
        manager.notify(14000 + (id.hashCode() and Int.MAX_VALUE) % 12000, notification)
    }
}
