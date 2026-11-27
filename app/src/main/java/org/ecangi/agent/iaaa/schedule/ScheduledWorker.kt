package org.ecangi.agent.iaaa.schedule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.MemoryProvider
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** Runs one reminder or one daily task at its time and shows the result as a notification. */
class ScheduledWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private const val ID = "schedule_id"
        private const val CHANNEL = "eagle_reminders"

        /** Marks a scheduled run: it may answer, but never create, change or cancel schedules (no loops). */
        object ScheduledRun : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
            object Key : kotlin.coroutines.CoroutineContext.Key<ScheduledRun>
        }

        fun store(context: Context) = ScheduleStore(File(context.filesDir, "schedules.json"))

        /** (Re)plans the next run of an entry; a switched-off entry is cancelled. */
        fun plan(context: Context, e: ScheduleStore.Entry, now: LocalDateTime = LocalDateTime.now()) {
            val wm = WorkManager.getInstance(context)
            val name = "eagle-schedule-" + e.id
            if (!e.enabled) { wm.cancelUniqueWork(name); return }
            val at = if (e.daily) ScheduleStore.timeOfDay(e.time)?.let { ScheduleStore.nextDaily(now, it) }
                else runCatching { LocalDateTime.parse(e.time) }.getOrNull()
            if (at == null) return
            val delay = Duration.between(now, at).toMillis().coerceAtLeast(0)
            wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ScheduledWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS).setInputData(workDataOf(ID to e.id)).build())
        }

        fun notificationsAllowed(context: Context): Boolean =
            (android.os.Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED) && context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

        fun notify(context: Context, id: String, title: String, text: String) {
            if (!notificationsAllowed(context)) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle reminders", NotificationManager.IMPORTANCE_HIGH))
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(title).setContentText(text.take(200))
                .setStyle(Notification.BigTextStyle().bigText(text.take(3000))).setAutoCancel(true)
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                builder.setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE))
            }
            manager.notify(id.hashCode() and Int.MAX_VALUE, builder.build())
        }
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString(ID) ?: return Result.success()
        val ctx = applicationContext
        val s = store(ctx)
        val e = s.get(id)?.takeIf { it.enabled } ?: return Result.success()
        if (!e.daily) {
            notify(ctx, e.id, "تذكير / Reminder", e.text)
            s.update(e.id) { it.copy(enabled = false, lastRun = LocalDateTime.now().toString().take(16)) }
            return Result.success()
        }
        val answer = runCatching {
            val memory = MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }
            val reply = kotlinx.coroutines.withContext(ScheduledRun) {
                org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, DenyAllAuthorizations(), e.text, emptyList())
            }
            org.ecangi.agent.cleanv2.ChatTurn.reply(reply, AnswerSourceFlow(), { "تعذّر الرد ($it)" }, question = e.text).message.content
        }.getOrElse { "تعذّر تنفيذ المهمة: " + it.javaClass.simpleName }
        notify(ctx, e.id, "Eagle — " + e.text.take(60), answer)
        s.update(e.id) { it.copy(lastRun = LocalDateTime.now().toString().take(16), lastResult = answer.take(4000)) }?.let { plan(ctx, it) }
        return Result.success()
    }
}
