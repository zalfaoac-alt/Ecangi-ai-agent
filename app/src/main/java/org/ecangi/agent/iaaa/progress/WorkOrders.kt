package org.ecangi.agent.iaaa.progress

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.BackgroundTaskNotifier
import org.ecangi.agent.iaaa.BackgroundTaskStopReceiver
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.notice.Notices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What he may order while work runs: from the notice, and from the same message in the chat. */
internal object WorkOrders {
    enum class Answer { TAKEN, SECRET, OVER, NOT_KEPT }

    fun change(context: Context, taskId: String, words: String): Answer = when {
        SecretFilter.isSecret(words) -> Answer.SECRET   // the words go out as web searches
        else -> order(context, taskId, WorkLog.Wish.CHANGE, words)
    }

    fun finish(context: Context, taskId: String): Answer = order(context, taskId, WorkLog.Wish.FINISH, "")

    private fun order(context: Context, taskId: String, wish: WorkLog.Wish, words: String): Answer = when {
        !running(BackgroundTaskStore(context.filesDir).get(taskId)) -> Answer.OVER
        WorkLog.of(context, taskId).order(wish, words) -> Answer.TAKEN
        else -> Answer.NOT_KEPT
    }

    fun running(task: BackgroundTaskStore.Task?): Boolean =
        task?.state == BackgroundTaskStore.State.RUNNING || task?.state == BackgroundTaskStore.State.QUEUED

    fun words(answer: Answer, wish: WorkLog.Wish): String = when (answer) {
        Answer.TAKEN -> if (wish == WorkLog.Wish.CHANGE) tr("وصل طلبك. أغيّر الاتجاه بعد الخطوة الجارية.")
            else tr("وصل طلبك. أنهي الخطوة الجارية ثم أكتب لك ما لديّ.")
        Answer.SECRET -> tr("في كلامك ما يشبه كلمة سر أو رقماً سرياً، فلم أرسله إلى البحث. اكتبه من دونه.")
        Answer.OVER -> tr("انتهى هذا العمل أو توقف.")
        Answer.NOT_KEPT -> tr("تعذّر حفظ طلبك. أعد المحاولة.")
    }

    /** Android shows three buttons at most; leaving the notice alone means «go on». */
    fun attach(context: Context, builder: Notification.Builder, taskId: String) {
        val change = Notification.Action.Builder(null, tr("غيّر الاتجاه"), act(context, taskId,
            WorkOrderReceiver.CHANGE, true))
            .addRemoteInput(RemoteInput.Builder(WorkOrderReceiver.WORDS).setLabel(tr("ماذا تريد بدلاً من ذلك؟"))
                .build())
        val finish = Notification.Action.Builder(null, tr("أعطني ما لديك"), act(context, taskId,
            WorkOrderReceiver.FINISH, false))
        listOf(change, finish).forEach { builder.addAction(locked(it).build()) }
        attachStop(context, builder, taskId)
    }

    fun attachStop(context: Context, builder: Notification.Builder, taskId: String) {
        val stop = PendingIntent.getBroadcast(context, BackgroundTaskNotifier.identifier(taskId),
            Intent(context, BackgroundTaskStopReceiver::class.java).setAction(BackgroundTaskNotifier.STOP_ACTION)
                .setData(Uri.parse("eagle-work:stop:$taskId")).putExtra(BackgroundTaskNotifier.EXTRA_TASK_ID, taskId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        builder.addAction(Notification.Action.Builder(null, tr("أوقف"), stop).build())
    }

    /** Anyone may stop the work from a locked phone; only he may steer it. */
    private fun locked(action: Notification.Action.Builder) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) action.setAuthenticationRequired(true) else action

    /** The reply needs a changeable intent; it names this app's own receiver, so no other app can redirect it. */
    private fun act(context: Context, taskId: String, action: String, reply: Boolean): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(context, WorkOrderReceiver::class.java).setAction(action)
            .setData(Uri.parse("eagle-work:$action:$taskId")).putExtra(BackgroundTaskNotifier.EXTRA_TASK_ID, taskId),
            PendingIntent.FLAG_UPDATE_CURRENT or if (!reply) PendingIntent.FLAG_IMMUTABLE
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
}

/** Not exported: only Eagle's own notice reaches it. */
class WorkOrderReceiver : BroadcastReceiver() {
    companion object {
        const val CHANGE = "org.ignacio.aiagent.WORK_CHANGE"
        const val FINISH = "org.ignacio.aiagent.WORK_FINISH"
        const val WORDS = "work_words"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val wish = when (intent.action) {
            CHANGE -> WorkLog.Wish.CHANGE
            FINISH -> WorkLog.Wish.FINISH
            else -> return
        }
        val taskId = intent.getStringExtra(BackgroundTaskNotifier.EXTRA_TASK_ID)
            ?.takeIf { it.matches(Regex("[a-fA-F0-9-]{36}")) }
        val words = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(WORDS)?.toString().orEmpty()
        if (taskId == null || wish == WorkLog.Wish.CHANGE && words.isBlank()) return
        val async = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val answer = if (wish == WorkLog.Wish.CHANGE) WorkOrders.change(app, taskId, words)
                    else WorkOrders.finish(app, taskId)
                // The same notice answers him; without this the phone keeps showing his reply as still being sent.
                Notices.post(app, WorkReporter.answer(taskId, WorkOrders.words(answer, wish)))
            } finally { async.finish() }
        }
    }
}
