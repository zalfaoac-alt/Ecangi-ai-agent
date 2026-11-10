package org.ecangi.agent

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class DailyCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (EngineControls(applicationContext).stopped) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return Result.success()
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("ignacio_daily", "Daily reminders", NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(4401, NotificationCompat.Builder(applicationContext, "ignacio_daily")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Ignacio AI agent")
            .setContentText("Review your pending tasks")
            .setAutoCancel(true).build())
        return Result.success()
    }
}
