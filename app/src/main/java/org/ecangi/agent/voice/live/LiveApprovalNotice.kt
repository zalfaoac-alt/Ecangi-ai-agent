package org.ecangi.agent.voice.live

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** Separate alert from the quiet microphone notification. A tap can only open review. */
internal object LiveApprovalNotice {
    const val ID = 7107
    const val TASK_ID = 7108
    private const val TASK_CHANNEL = "eagle_voice_task_updates"
    private const val CHANNEL = "eagle_voice_review"
    internal const val TITLE = "إيجل — موافقة مطلوبة"

    fun reviewIntent(context: Context) = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun post(context: Context, manager: NotificationManager) =
        postGeneric(context, manager, ID, CHANNEL, "موافقات إيجل الصوتية", NotificationManager.IMPORTANCE_HIGH,
            TITLE, LiveApprovalText.pendingNotice())

    fun postTaskUpdate(context: Context, manager: NotificationManager) =
        postGeneric(context, manager, TASK_ID, TASK_CHANNEL, "تحديثات مهام إيجل الصوتية", NotificationManager.IMPORTANCE_DEFAULT,
            "إيجل — تحديث المهام", "تغيّرت حالة مهمة صوتية. افتح إيجل لرؤية النتيجة.")

    private fun postGeneric(context: Context, manager: NotificationManager, id: Int, channel: String,
                            name: String, importance: Int, title: String, message: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(NotificationChannel(channel, name, importance))
        if (!manager.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(context, id, reviewIntent(context), PendingIntent.FLAG_IMMUTABLE)
        val generic = Notification.Builder(context, channel).setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title).setContentText(message)
        manager.notify(id, generic.setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true).build())
    }
}
