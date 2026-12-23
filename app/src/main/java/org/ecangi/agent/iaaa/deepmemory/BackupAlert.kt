package org.ecangi.agent.iaaa.deepmemory

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.ecangi.agent.R

/** Copies that keep failing are said outside the app too. The notice names no memory and no place. */
internal object BackupAlert {
    private const val CHANNEL = "eagle-memory-backup"
    private const val ID = 9071

    /** Pure: when each fault began; protection he never asked for is not a fault. */
    fun faults(problem: BackupProblem?, since: Long, targets: Collection<TargetStatus>): List<Long> =
        targets.map { it.failingSince } + if (problem == null || problem == BackupProblem.NO_CREDENTIAL) 0L else since

    fun postIfDue(context: Context, ledger: BackupLedger, now: Long = System.currentTimeMillis()) {
        val faults = faults(ledger.problem, ledger.problemSince, BackupTarget.entries.map(ledger::status))
        val manager = context.getSystemService(NotificationManager::class.java)
        val due = RecoveryReadiness.shouldAlert(faults, ledger.alertedAt, now)
        if (manager == null || !due || !permitted(context)) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.recovery_title),
            NotificationManager.IMPORTANCE_DEFAULT))
        val notice = Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(R.string.recovery_alert_title))
            .setContentText(context.getString(R.string.recovery_alert_text)).setAutoCancel(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            notice.setContentIntent(PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_IMMUTABLE))
        }
        manager.notify(ID, notice.build())
        ledger.alertedAt = now
    }

    private fun permitted(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
