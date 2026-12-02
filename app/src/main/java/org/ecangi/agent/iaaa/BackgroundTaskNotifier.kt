package org.ecangi.agent.iaaa

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.ecangi.agent.cleanv2.CleanChatActivity

/** Ordinary notifications only. No foreground service or setForeground calls. */
class BackgroundTaskNotifier(private val context: Context) {
    companion object {
        const val CHANNEL = "ignacio_background_tasks"
        const val STOP_ACTION = "org.ignacio.aiagent.STOP_BACKGROUND_TASK"
        const val EXTRA_TASK_ID = "background_task_id"
        const val STOPPED_TIMEOUT_MILLIS = 5_000L
        enum class ResultKind { COMPLETE, FAILED, PAUSED }
        fun resultText(kind: ResultKind): String = when (kind) {
            ResultKind.COMPLETE -> "اكتمل البحث الخلفي. افتح إيجل للاطلاع على النتيجة."
            ResultKind.FAILED -> "تعذّر إكمال البحث الخلفي. افتح إيجل للمراجعة."
            ResultKind.PAUSED -> "توقّف البحث مؤقتاً. يمكنك استئنافه من إيجل."
        }
        fun resultIdentifier(taskId: String): Int = identifier(taskId + ":result")
        fun stoppedIdentifier(taskId: String): Int = identifier(taskId + ":stopped")
        fun shouldConfirmStop(stopped: Boolean) = stopped
        fun canNotify(permissionGranted: Boolean) = permissionGranted
        fun identifier(taskId: String): Int = taskId.hashCode() and Int.MAX_VALUE
    }
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun show(taskId: String, step: Int, total: Int): Boolean {
        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!canNotify(permissionGranted)) return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle tasks",
            NotificationManager.IMPORTANCE_LOW))
        val launch = PendingIntent.getActivity(context, identifier(taskId),
            Intent(context, CleanChatActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getBroadcast(context, identifier(taskId),
            Intent(context, BackgroundTaskStopReceiver::class.java)
                .setAction(STOP_ACTION).putExtra(EXTRA_TASK_ID, taskId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Eagle — المهمة الخلفية")
            .setContentText("الخطوة $step من $total")
            .setContentIntent(launch).setOnlyAlertOnce(true).setOngoing(false)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
        manager.cancel(resultIdentifier(taskId))
        manager.notify(identifier(taskId), notification)
        return true
    }
    /** Separate ID prevents a late Worker's clear() from erasing the stop confirmation. */
    fun showStopped(taskId: String): Boolean {
        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!canNotify(permissionGranted)) return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle tasks",
            NotificationManager.IMPORTANCE_LOW))
        manager.cancel(identifier(taskId))
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Eagle")
            .setContentText("تم إيقاف المهمة الخلفية")
            .setAutoCancel(true)
            .setTimeoutAfter(STOPPED_TIMEOUT_MILLIS)
            .build()
        manager.notify(stoppedIdentifier(taskId), notification)
        return true
    }

    /** Status only: never copy the query, sources, filenames or exception text into a notification. */
    fun showOutcome(taskId: String, kind: ResultKind): Boolean {
        clear(taskId)
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle tasks", NotificationManager.IMPORTANCE_LOW))
        val launch = PendingIntent.getActivity(context, resultIdentifier(taskId),
            Intent(context, CleanChatActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Eagle")
            .setContentText(resultText(kind))
            .setContentIntent(launch)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true).build()
        manager.notify(resultIdentifier(taskId), notification)
        return true
    }

    fun clear(taskId: String) { manager.cancel(identifier(taskId)) }
}
