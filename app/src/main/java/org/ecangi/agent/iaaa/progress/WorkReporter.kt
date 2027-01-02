package org.ecangi.agent.iaaa.progress

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.ForegroundInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.BackgroundTaskNotifier
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices

/**
 * Keeps long work alive and tells him where it has got to. Android may end ordinary background work after about ten
 * minutes, so it runs in front of the system under a lasting notice; while it runs he hears of it at his own pace.
 */
internal class WorkReporter(private val context: Context, private val taskId: String, private val title: String) {
    private val log = WorkLog.of(context, taskId)

    /** [raise] asks Android for the foreground. Refused, the work runs as ordinary background work and may be cut. */
    suspend fun <T> during(raise: suspend (ForegroundInfo) -> Unit, work: suspend () -> T): T = coroutineScope {
        log.reopen()
        if (!log.note(WorkLog.Kind.STARTED, "start", title) && cutOff(log.state().events)) log.note(
            WorkLog.Kind.CUT, "cut")
        val front = front(raise)
        if (!front) BackgroundTaskNotifier(context).show(taskId, ProgressWords.line(log.state()))
        val clock = launch {
            var shown = ""
            while (isActive) {
                tell()
                val line = ProgressWords.line(log.state())
                if (line != shown) {
                    shown = line
                    if (front) front(raise) else BackgroundTaskNotifier(context).show(taskId, line)
                }
                delay(LOOK)
            }
        }
        try { work() } finally { clock.cancel() }
    }

    private fun tell() {
        val now = System.currentTimeMillis()
        if (!ProgressWords.due(log.state(), now, WorkPace.minutes(context) * ProgressWords.MINUTE)) return
        val said = log.said(ProgressWords.message(title, log.state(), now))
        Notices.post(context, Notice(NoticeKind.WORK_NEWS, newsKey(taskId), tr("أين وصل العمل"), said.text,
            NoticePlace.CHAT, taskId, occasion = said.at.toString())) { WorkOrders.attach(context, it, taskId) }
    }

    private suspend fun front(raise: suspend (ForegroundInfo) -> Unit): Boolean {
        val shown: Notification = Notices.lasting(context, Notice(NoticeKind.PROGRESS, "running:$taskId",
            tr("العمل مستمر"), ProgressWords.line(log.state()), NoticePlace.BACKGROUND, taskId, frontId(taskId))) {
            it.setOnlyAlertOnce(true).setAutoCancel(false).setOngoing(true)
            WorkOrders.attachStop(context, it, taskId)
        } ?: return false
        return try {
            raise(ForegroundInfo(frontId(taskId), shown, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC))
            true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }   // Android allows it only from the front of the phone, and not for ever
    }

    companion object {
        private const val LOOK = 5_000L

        /** Pure: the last thing known was a step under way, so the earlier run did not end by itself. */
        internal fun cutOff(events: List<WorkLog.Event>): Boolean = events.lastOrNull()?.kind in
            setOf(WorkLog.Kind.LOOKING, WorkLog.Kind.READING, WorkLog.Kind.WRITING)

        fun answer(taskId: String, words: String) = Notice(NoticeKind.WORK_NEWS, newsKey(taskId), tr("أين وصل العمل"),
            words, NoticePlace.CHAT, taskId, occasion = System.currentTimeMillis().toString())

        fun newsKey(taskId: String) = "work-news:$taskId"
        fun frontId(taskId: String): Int = ("running:$taskId").hashCode() and Int.MAX_VALUE

        /** Once the work is over, whichever way, what was said of its course no longer holds. */
        fun settle(context: Context, taskId: String, task: BackgroundTaskStore.Task?) {
            if (WorkOrders.running(task)) return
            if (task == null) WorkLog.erase(context.noBackupFilesDir, taskId) else WorkLog.of(context, taskId).close()
            Notices.withdraw(context, newsKey(taskId))
        }
    }
}
