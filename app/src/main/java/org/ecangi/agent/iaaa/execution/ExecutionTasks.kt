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
import androidx.work.Operation
import androidx.work.WorkManager
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

/** The app side of long tasks: where they are stored, when the worker runs next, and what the owner is told. */
object ExecutionTasks {
    const val WORK = "eagle-execution" // Existing APKs may already have persisted members on this lane.
    internal const val WORK_NOW = "eagle-execution-now-v2"
    internal const val WAKE_TAG = "eagle-execution-wake-v2"
    const val RESOURCE_WAIT = 15 * 60_000L
    private const val CHANNEL = "eagle_long_tasks"
    internal const val STORE_UNAVAILABLE = "تعذّر فتح سجل المهام بأمان. لن تُستأنف المهام تلقائيًا فوق نسخة قديمة."

    internal fun notifyUnavailable(context: Context) =
        notifyText(context, "exec:store-unavailable", STORE_UNAVAILABLE)

    fun goals(context: Context): GoalStore {
        DeviceKey.init(context)
        return GoalStore(File(context.filesDir, "execution/goals.json").also { it.parentFile?.mkdirs() })
    }

    fun store(context: Context): ExecutionStore {
        DeviceKey.init(context)
        return ExecutionStore(File(context.filesDir, "execution/tasks.json").also { it.parentFile?.mkdirs() })
    }

    data class Wake(val delayMillis: Long, val network: Boolean)

    /** Clock retries and network-constrained checks cannot block each other. */
    internal fun nextWakes(tasks: List<ExecutionStore.Task>, now: Long): List<Wake> {
        val stale = tasks.filter { it.state == State.RUNNING }
            .minOfOrNull { ((it.leaseAt ?: 0) + TaskRunner.STALE_LEASE - now).coerceAtLeast(0) }
        val live = tasks.filter { t -> t.state in setOf(State.QUEUED, State.RETRYING,
            State.WAITING_FOR_RESOURCE, State.VERIFYING) && TaskOrder.ready(t, tasks) }
        if (live.any { it.state == State.QUEUED || it.state == State.VERIFYING }) return listOf(Wake(0, false))
        val retry = live.filter { it.state == State.RETRYING }
            .minOfOrNull { ((it.retryAt ?: now) - now).coerceAtLeast(0) }
        val deadline = tasks.filter { !it.state.terminal && it.deadline != null && it.deadline > now }
            .minOfOrNull { it.deadline!! - now }
        val waiting = live.filter { it.state == State.WAITING_FOR_RESOURCE }
        val (online, local) = waiting.partition { RetryPolicy.requiresNetwork(it.current?.output.orEmpty()) }
        val localDue = local.minOfOrNull { (it.updated + RetryPolicy.RECHECK_MILLIS - now).coerceAtLeast(0) }
        val networkWake = if (online.isNotEmpty()) Wake(RESOURCE_WAIT, true) else null
        return listOfNotNull(listOfNotNull(retry, stale, deadline, localDue).minOrNull()?.let { Wake(it, false) }, networkWake)
    }

    fun nextWake(tasks: List<ExecutionStore.Task>, now: Long): Wake? =
        nextWakes(tasks, now).minWithOrNull(compareBy<Wake> { it.delayMillis }.thenByDescending { it.network })

    fun scheduleLater(context: Context) = enqueue(context, Wake(RESOURCE_WAIT, false), System.currentTimeMillis())

    /** Backoff is local to this wake: an unrelated owner request may still wake the drain now. */
    fun schedule(context: Context, minDelay: Long = 0) {
        val now = System.currentTimeMillis()
        val wakes = try {
            nextWakes(store(context).all(), now)
        } catch (_: ExecutionStore.UncertainGeneration) {
            notifyUnavailable(context)
            return
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            listOf(Wake(RESOURCE_WAIT, false))
        }
        wakes.forEach { enqueue(context, it.copy(delayMillis = maxOf(it.delayMillis, minDelay)), now) }
    }

    internal fun enqueueDrain(context: Context): Operation =
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<ExecutionWorker>().build())

    private fun enqueue(context: Context, wake: Wake, now: Long) {
        if (!wake.network && wake.delayMillis == 0L) {
            enqueueDrain(context)
            return
        }
        val slot = ExecutionWakeWorker.slot(now + wake.delayMillis)
        val trigger = OneTimeWorkRequestBuilder<ExecutionWakeWorker>()
            .setInitialDelay((slot - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .addTag(WAKE_TAG)
            .apply { if (wake.network) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()) }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(ExecutionWakeWorker.workName(slot, wake.network),
            ExistingWorkPolicy.KEEP, trigger)
    }

    private val attendedScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * He is here (chat or voice): run the steps that need no button now, one after another, instead of leaving
     * them to the background worker, which cannot touch the screen. Stops at the first step that needs him.
     */
    fun runWhileHeIsHere(context: Context, taskId: String, present: () -> Boolean = { AppPresence.here() }) {
        val app = context.applicationContext
        attendedScope.launch {
            try {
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
            } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
                notifyUnavailable(app)
            }
        }
    }

    /** Pure: the line he sees for a task that needs him or has finished (null = nothing to tell). */
    fun message(t: ExecutionStore.Task): String? = when (t.state) {
        State.WAITING_FOR_APPROVAL -> "مهمة «${t.goal.take(60)}» تنتظر موافقتك أو وجودك على الهاتف: ${t.current?.title.orEmpty()}"
        State.COMPLETED -> if (StepVerifier.allVerified(t)) "انتهت مهمة «${t.goal.take(60)}» وتم التحقق من كل خطواتها."
            else "انتهت مهمة «${t.goal.take(60)}» بعد تأكيدك لنتيجتها."
        State.AWAITING_CONFIRMATION -> "انتهت مهمة «${t.goal.take(60)}»؛ بعض خطواتها لم تُثبت نتيجتها، وتنتظر تأكيدك للنتيجة (التفاصيل في التطبيق)."

        State.FAILED -> "توقفت مهمة «${t.goal.take(60)}»: ${t.steps.count { it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED }} من ${t.steps.size} خطوات تمّت. افتح إيجل لترى السبب."
        State.CANCELLED -> if (t.goalId.isBlank() || t.dependsOn.isEmpty()) "تم إلغاء المهمة. افتح إيجل للتفاصيل."
            else "مهمة «${t.goal.take(60)}» لم تبدأ لأن مهمة قبلها في الهدف نفسه لم تكتمل. اطلب من إيجل خطة جديدة للهدف."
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
