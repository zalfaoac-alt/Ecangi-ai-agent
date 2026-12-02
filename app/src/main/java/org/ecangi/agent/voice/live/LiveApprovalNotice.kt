package org.ecangi.agent.voice.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context

/** Private, high-priority review alert; never grants approval or reveals the request. */
internal object LiveApprovalNotice {
    const val ID = 73103
    private const val CHANNEL = "eagle_live_approval_requests_v1"
    data class Plan(val requestId: Long, val title: String, val body: String)

    fun plan(request: LiveApprovalQueue.Request?): Plan? = request?.let {
        Plan(it.id, "Eagle — موافقتك مطلوبة", "افتح الطلب لمراجعة التفاصيل والموافقة أو الرفض.")
    }

    fun install(manager: NotificationManager) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle — طلبات الموافقة",
            NotificationManager.IMPORTANCE_HIGH))
    }

    fun publish(context: Context, request: LiveApprovalQueue.Request?,
                reviewIntent: (Long) -> PendingIntent, rejectAction: (Long) -> Notification.Action) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            val notice = plan(request)
            if (notice == null) manager.cancel(ID)
            else {
                val review = reviewIntent(notice.requestId)
                manager.notify(ID, Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(notice.title).setContentText(notice.body)
                    .setCategory(Notification.CATEGORY_EVENT)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setContentIntent(review)
                    .addAction(Notification.Action.Builder(null, "عرض وموافقة", review).build())
                    .addAction(rejectAction(notice.requestId))
                    .setOngoing(true).build())
            }
        }.onFailure { android.util.Log.w("EagleLive", "APPROVAL_NOTICE_UNAVAILABLE") }
    }
}
