package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.iaaa.QuietHours
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Generic local alert; no private profile, identifier, or vacancy details on the lock screen. */
internal object RadarNotification {
    private const val CHANNEL = "eagle-radar"
    private const val ID = 9061
    private const val NOTIFICATION_PERMISSION_SDK = 33

    internal fun allowed(sdk: Int, permission: Boolean, enabled: Boolean, channelEnabled: Boolean): Boolean =
        (sdk < NOTIFICATION_PERMISSION_SDK || permission) && enabled && channelEnabled

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }

    fun post(context: Context): AlertDelivery = try {
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        val ar = org.ecangi.agent.cleanv2.AppLanguage.current(context) == "ar"
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            if (ar) "رادار الفرص" else "Radar des opportunités", NotificationManager.IMPORTANCE_DEFAULT))
        if (!allowed(Build.VERSION.SDK_INT,
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED,
                manager.areNotificationsEnabled(),
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)) {
            AlertDelivery.BLOCKED
        } else {
            val notification = Notification.Builder(context, QuietHours.channelFor(context, CHANNEL))
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(if (ar) "رادار إيغل" else "Radar Eagle")
                .setContentText(if (ar) "فرص جديدة للمراجعة" else "Nouvelles opportunités à examiner")
                .setAutoCancel(true).setVisibility(Notification.VISIBILITY_SECRET)
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                notification.setContentIntent(PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_IMMUTABLE))
            }
            manager.notify(ID, notification.build())
            AlertDelivery.POSTED
        }
    } catch (_: Exception) {
        AlertDelivery.UNKNOWN
    }
}

internal fun deliveryLabel(state: RadarState, ar: Boolean): String = when (state.delivery) {
    AlertDelivery.NONE -> radarText(ar, "لم يُسجّل إشعار", "Aucune notification enregistrée")
    AlertDelivery.RESERVED, AlertDelivery.UNKNOWN ->
        radarText(ar, "وصول الإشعار غير مؤكد", "Réception de la notification non confirmée")
    AlertDelivery.POSTED -> radarText(ar, "قبل أندرويد الإشعار؛ وصوله غير مثبت",
        "Notification acceptée par Android ; réception non vérifiée")
    AlertDelivery.BLOCKED -> radarText(ar, "الإشعار محجوب", "Notification bloquée")
}
