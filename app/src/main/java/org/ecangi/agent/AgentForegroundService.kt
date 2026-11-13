package org.ecangi.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.room.withTransaction

/** Runs one persisted task independently of Activity lifecycle. */
class AgentForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var active: Job? = null
    private val engine by lazy { PersistentTaskEngine(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Ignacio active tasks", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_RUN || active?.isActive == true) return START_REDELIVER_INTENT
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_REDELIVER_INTENT
        // Conversation identity is read from persisted task.
        val launch = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Ignacio AI agent")
            .setContentText("Agent task running — tap to review approvals")
            .setContentIntent(launch).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(101, notification)
        active = scope.launch {
            try {
                val state = AgentTaskRunner.run(applicationContext, taskId)
                if (state == TaskState.COMPLETED || state == TaskState.FAILED) {
                    publishCompletion(taskId, state == TaskState.COMPLETED)
                }
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_REDELIVER_INTENT
    }

    /** Post completion status after the task and chat result have been persisted. */
    private fun publishCompletion(taskId: String, succeeded: Boolean) {
        val launch = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Ignacio AI agent")
            .setContentText(if (succeeded) "Task completed — open chat to view reply"
                else "Task failed — open Tasks for details")
            .setContentIntent(launch)
            .setAutoCancel(true)
            .build()
        val id = 1000 + (taskId.hashCode() and Int.MAX_VALUE) % 1000000
        getSystemService(NotificationManager::class.java).notify(id, notification)
    }

    override fun onDestroy() {
        SovereignApprovalGate.denyPending()
        scope.cancel()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_RUN = "org.ecangi.agent.RUN_TASK"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_CHAT_ID = "chat_id"
        private const val CHANNEL = "ignacio_tasks"
    }
}
