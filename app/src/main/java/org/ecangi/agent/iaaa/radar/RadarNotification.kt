package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Generic local alert; no private profile, identifier, or vacancy details on the lock screen. */
internal object RadarNotification {
    private const val KEY = "radar"
    private const val ID = 9061
    private const val NOTIFICATION_PERMISSION_SDK = 33

    internal fun allowed(sdk: Int, permission: Boolean, enabled: Boolean, channelEnabled: Boolean): Boolean =
        (sdk < NOTIFICATION_PERMISSION_SDK || permission) && enabled && channelEnabled

    fun cancel(context: Context) { Notices.withdraw(context, KEY, ID) }

    fun post(context: Context): AlertDelivery = try {
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        val ar = org.ecangi.agent.cleanv2.AppLanguage.current(context) == "ar"
        val channel = Notices.channel(context, NoticeKind.RADAR)
        if (!allowed(Build.VERSION.SDK_INT,
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED,
                manager.areNotificationsEnabled(),
                manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE)) {
            AlertDelivery.BLOCKED
        } else {
            val said = Notices.post(context, Notice(NoticeKind.RADAR, KEY, radarText(ar, "رادار إيغل", "Radar Eagle"),
                radarText(ar, "فرص جديدة للمراجعة", "Nouvelles opportunités à examiner"), NoticePlace.RADAR, id = ID))
            if (said.delivered) AlertDelivery.POSTED else AlertDelivery.BLOCKED
        }
    } catch (_: Exception) {
        AlertDelivery.UNKNOWN
    }
}

internal fun deliveryLabel(state: RadarState, ar: Boolean): String = when (state.delivery) {
    AlertDelivery.NONE -> radarText(ar, "لم يُسجّل إشعار", "Aucune notification enregistrée")
    AlertDelivery.RESERVED, AlertDelivery.UNKNOWN ->
        radarText(ar, "وصول الإشعار غير مؤكد", "Réception de la notification non confirmée")
    AlertDelivery.POSTED -> radarText(ar, "طُلب عرض الإشعار؛ وصوله غير مثبت",
        "Affichage de la notification demandé ; réception non vérifiée")
    AlertDelivery.BLOCKED -> radarText(ar, "الإشعار محجوب", "Notification bloquée")
}
