package org.ecangi.agent.execution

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
import org.ecangi.agent.cleanv2.CleanChatActivity

/** Non-sensitive task result notifications. Never shows prompts, messages or files. */
object TaskCompletionNotifier {
    private const val CHANNEL = "ignacio_verified_task_outcomes"
    fun messageFor(state: String): String = when (state) {
        "AWAITING_APPROVAL" -> "A task needs your review in Ignacio."
        "VERIFIED_LOCAL" -> "Task finished and locally verified. Open Ignacio for details."
        "EXECUTED_UNVERIFIED", "PARTIALLY_EXECUTED" ->
            "Task reached a result. Review verification details in Ignacio."
        "REPORTED" -> "Research response is available. Open Ignacio to review."
        "FAILED" -> "Task failed. Open Ignacio for the specific reason."
        "CANCELLED" -> "Task was cancelled."
        else -> "Task status changed. Open Ignacio to review."
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun post(context: Context, taskId: String, state: String) {
        if (state !in setOf("AWAITING_APPROVAL", "VERIFIED_LOCAL",
                "EXECUTED_UNVERIFIED", "PARTIALLY_EXECUTED", "REPORTED",
                "FAILED", "CANCELLED")) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return
        try {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,
                "Ignacio task outcomes", NotificationManager.IMPORTANCE_DEFAULT))
            val launch = PendingIntent.getActivity(context, 0,
                Intent(context, CleanChatActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle("Ignacio AI agent")
                .setContentText(messageFor(state))
                .setContentIntent(launch)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true).build()
            manager.notify(40000 + (taskId.hashCode() and Int.MAX_VALUE) % 20000,
                notification)
        } catch (_: Exception) {
            // Notification failure must not turn a persisted task into a failed task.
        }
    }
}
