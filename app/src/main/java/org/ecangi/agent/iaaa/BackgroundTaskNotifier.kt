package org.ecangi.agent.iaaa

import org.ecangi.agent.cleanv2.tr
import android.app.NotificationManager
import android.content.Context
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeIdentity
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices

/** Ordinary notices of background tasks; the lasting one of running work is made by WorkReporter. */
class BackgroundTaskNotifier(private val context: Context) {
    companion object {
        const val CHANNEL = "ignacio_background_tasks"
        const val STOP_ACTION = "org.ignacio.aiagent.STOP_BACKGROUND_TASK"
        const val EXTRA_TASK_ID = "background_task_id"
        const val STOPPED_TIMEOUT_MILLIS = 5_000L
        private const val TITLE_SHOWN = 60
        fun stoppedIdentifier(taskId: String): Int = identifier(taskId + ":stopped")
        fun shouldConfirmStop(stopped: Boolean) = stopped
        fun canNotify(permissionGranted: Boolean) = permissionGranted
        fun identifier(taskId: String): Int = taskId.hashCode() and Int.MAX_VALUE
    }
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /** For work Android does not run in front: the same words, in an ordinary notice. */
    fun show(taskId: String, line: String): Boolean = Notices.post(context, Notice(
        NoticeKind.PROGRESS, "background:$taskId", "Eagle — " + tr("المهمة الخلفية"), line,
        NoticePlace.BACKGROUND, taskId, identifier(taskId))) {
        it.setOnlyAlertOnce(true).setAutoCancel(false)
        org.ecangi.agent.iaaa.progress.WorkOrders.attachStop(context, it, taskId)
    }.outcome == NoticeOutcome.POSTED

    /** Separate ID prevents a late Worker's clear() from erasing the stop confirmation. */
    fun showStopped(taskId: String): Boolean {
        manager.cancel(NoticeIdentity.tag("background:$taskId"), identifier(taskId))
        return Notices.post(context, Notice(NoticeKind.PROGRESS, "background-stopped:$taskId", "Eagle",
            tr("تم إيقاف المهمة الخلفية"), NoticePlace.BACKGROUND, taskId, stoppedIdentifier(taskId))) {
            it.setTimeoutAfter(STOPPED_TIMEOUT_MILLIS)
        }.outcome == NoticeOutcome.POSTED
    }

    /** The work he left running has ended, or stopped by a fault and waits for him: said once, and it leads there. */
    fun showEnd(taskId: String, title: String, finished: Boolean): Boolean {
        val words = if (finished) tr("انتهت المهمة الخلفية «%s». افتحها لترى النتيجة.", title.take(TITLE_SHOWN))
            else tr("توقفت المهمة الخلفية «%s» قبل أن تكتمل. افتحها لتكملها.", title.take(TITLE_SHOWN))
        return Notices.post(context, Notice(if (finished) NoticeKind.TASKS else NoticeKind.NEEDS_YOU,
            "background-end:$taskId", "Eagle", words, NoticePlace.BACKGROUND, taskId)).delivered
    }

    fun showResearchEnd(taskId: String, report: org.ecangi.agent.iaaa.research.ResearchTaskReport?): Boolean {
        val words = when (report?.assessedComplete) {
            true -> tr("تقرير البحث متاح في المهام الخلفية")
            false -> tr("انتهى البحث بنتيجة جزئية؛ راجع التقرير والحدود")
            null -> tr("توقف البحث قبل اكتماله؛ راجع حالة المهمة")
        }
        return Notices.post(context, Notice(if (report == null) NoticeKind.NEEDS_YOU else NoticeKind.TASKS,
            "background-end:$taskId", "Eagle", words, NoticePlace.BACKGROUND, taskId)).delivered
    }

    /** The task went on, was stopped or removed: what was said of its end no longer holds. */
    fun clearEnd(taskId: String) { Notices.withdraw(context, "background-end:$taskId") }

    fun clear(taskId: String) { manager.cancel(NoticeIdentity.tag("background:$taskId"), identifier(taskId)) }
}
