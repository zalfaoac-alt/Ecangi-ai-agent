package org.ecangi.agent.iaaa.execution

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

/** The app side of long tasks: where they are stored, when the worker runs next, and what the owner is told. */
object ExecutionTasks {
    const val WORK = "eagle-execution"
    const val RESOURCE_WAIT = 15 * 60_000L
    internal const val BLOCKED_DEPENDENCY_NOTICE = "blocked: an earlier task of this goal did not complete — a new plan is needed"
    private const val CHANNEL = "eagle_long_tasks"

    fun goals(context: Context): GoalStore {
        DeviceKey.init(context)
        return GoalStore(File(context.filesDir, "execution/goals.json").also { it.parentFile?.mkdirs() })
    }

    fun store(context: Context): ExecutionStore {
        DeviceKey.init(context)
        return ExecutionStore(File(context.filesDir, "execution/tasks.json").also { it.parentFile?.mkdirs() })
    }

    /** Pure: when the worker should wake next (null = nothing to do on its own) and whether it needs the network. */
    data class Wake(val delayMillis: Long, val network: Boolean)
    fun nextWake(tasks: List<ExecutionStore.Task>, now: Long): Wake? {
        // A step left RUNNING is looked at again once its lease is stale (the worker or app died mid-step).
        val stale = tasks.filter { it.state == State.RUNNING }.map { ((it.leaseAt ?: 0) + TaskRunner.STALE_LEASE - now).coerceAtLeast(0) }.minOrNull()
        // Audit T7-006: a task waiting for an earlier one does not wake the worker; the earlier one's progress or his
        // approval/confirmation does. A deadline wakes it once to tell him (T7-005).
        val live = tasks.filter { (it.state == State.QUEUED || it.state == State.RETRYING || it.state == State.WAITING_FOR_RESOURCE ||
            it.state == State.VERIFYING) && TaskOrder.ready(it, tasks) }
        val deadline = tasks.filter { !it.state.terminal && it.deadline != null && it.deadline > now }.minOfOrNull { it.deadline!! - now }
        if (live.isEmpty()) return listOfNotNull(stale, deadline).minOrNull()?.let { Wake(it, false) }
        if (live.any { it.state == State.QUEUED || it.state == State.VERIFYING }) return Wake(0, false)
        val retry = live.mapNotNull { if (it.state == State.RETRYING) ((it.retryAt ?: now) - now).coerceAtLeast(0) else null }.minOrNull()
        // A missing resource is looked at again when the network is there, and not before a quarter of an hour
        // (a resource other than the network, e.g. the accessibility service, must not make it spin).
        val resource = if (live.any { it.state == State.WAITING_FOR_RESOURCE }) RESOURCE_WAIT else null
        val delay = listOfNotNull(retry, resource, stale, deadline).min()
        return Wake(delay, resource != null && resource <= minOf(retry ?: Long.MAX_VALUE, stale ?: Long.MAX_VALUE, deadline ?: Long.MAX_VALUE))
    }

    /** The worker could not read the task file: look again in a quarter of an hour, changing nothing. */
    fun scheduleLater(context: Context) = enqueue(context, Wake(RESOURCE_WAIT, false))

    /** [minDelay] > 0 when the last run could not move anything: never re-run at once in a loop. */
    fun schedule(context: Context, minDelay: Long = 0) {
        val wake = runCatching { nextWake(store(context).all(), System.currentTimeMillis()) }.getOrElse { Wake(RESOURCE_WAIT, false) } ?: return
        enqueue(context, wake.copy(delayMillis = maxOf(wake.delayMillis, minDelay)))
    }

    private fun enqueue(context: Context, wake: Wake) {
        val request = OneTimeWorkRequestBuilder<ExecutionWorker>().setInitialDelay(wake.delayMillis, TimeUnit.MILLISECONDS)
            .apply { if (wake.network) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()) }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    private val attendedScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * He is here (chat or voice): run the steps that need no button now, one after another, instead of leaving
     * them to the background worker, which cannot touch the screen. Stops at the first step that needs him.
     */
    fun runWhileHeIsHere(context: Context, taskId: String, present: () -> Boolean = { AppPresence.here() }) {
        val app = context.applicationContext
        attendedScope.launch {
            val store = store(app)
            var n = 0
            while (n++ < ExecutionWorker.MAX_STEPS_PER_RUN) {
                val t = store.get(taskId) ?: break
                // Corrective register R02: presence is checked before every step, never assumed from the start.
                val here = present()
                if (!here) break
                val env = TaskRunner.Env(attended = here, stopped = org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get(), now = System.currentTimeMillis())
                if (TaskRunner.advanceUntilStop(store, taskId, "attended", env, ExecutionTools.executor(app, t, attended = here)) != TaskRunner.Outcome.STEP_DONE) break
            }
            store.get(taskId)?.let { notify(app, it) }
        }
    }

    /** Pure: the line he sees for a task that needs him or has finished (null = nothing to tell). */
    fun message(t: ExecutionStore.Task): String? = when (t.state) {
        State.WAITING_FOR_APPROVAL -> "مهمة «${t.goal.take(60)}» تنتظر موافقتك أو وجودك على الهاتف: ${t.current?.title.orEmpty()}"
        State.COMPLETED -> if (StepVerifier.allVerified(t)) "انتهت مهمة «${t.goal.take(60)}» وتم التحقق من كل خطواتها."
            else if (t.resultConfirmed) "انتهت مهمة «${t.goal.take(60)}» بعد تأكيدك لنتيجتها."
            else "أُغلقت المهمة سابقًا، لكن شروطها لا يمكن إثباتها من السجل المحفوظ."
        State.AWAITING_CONFIRMATION -> "انتهت مهمة «${t.goal.take(60)}»؛ بعض خطواتها لم تُثبت نتيجتها، وتنتظر تأكيدك للنتيجة (التفاصيل في التطبيق)."

        State.FAILED -> "توقفت مهمة «${t.goal.take(60)}»: ${t.steps.count { it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED }} من ${t.steps.size} خطوات تمّت. افتح إيجل لترى السبب."
        State.CANCELLED -> if (t.audit.lastOrNull { it.event == TaskMachine.Event.CANCEL.name }?.detail == BLOCKED_DEPENDENCY_NOTICE)
            "أُوقفت مهمة «${t.goal.take(60)}» لأن مهمة تعتمد عليها لم تكتمل. افتح إيجل لمراجعة الخطة."
            else "تم إلغاء المهمة. افتح إيجل للتفاصيل."
        State.WAITING_FOR_RESOURCE -> "مهمة بانتظار مورد لازم. افتح إيجل للتفاصيل."
        State.PAUSED -> "مهمة «${t.goal.take(60)}» متوقفة (Stop)."
        State.OUTCOME_UNKNOWN -> "مهمة «${t.goal.take(60)}»: انقطعت خطوة «${t.current?.title.orEmpty()}» أثناء تنفيذها. لن أعيدها وحدي — افتح إيجل وقل لي إن حصلت."
        else -> null
    }

    fun notify(context: Context, t: ExecutionStore.Task) {
        notifyText(context, "exec:" + t.id, message(t) ?: return)
    }

    fun notifyText(context: Context, key: String, text: String) {
        postPrivateTaskMessage(context, key.hashCode() and Int.MAX_VALUE, CHANNEL, "Eagle long tasks",
            NotificationManager.IMPORTANCE_DEFAULT, text)
    }

    /** Shared final/status notification transport for both kinds of persistent task. */
    internal fun postPrivateTaskMessage(context: Context, notificationId: Int, channel: String, channelTitle: String,
                                        importance: Int, text: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(channel, channelTitle, importance))
        val open = PendingIntent.getActivity(context, notificationId, Intent(context, CleanChatActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(notificationId, Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_popup_sync).setContentTitle("Eagle").setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(context, channel).setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle("Eagle").setContentText("تحديث بشأن مهمة. افتح إيجل.").build())
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
        return true
    }
}
