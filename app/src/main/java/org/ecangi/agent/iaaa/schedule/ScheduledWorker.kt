package org.ecangi.agent.iaaa.schedule

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.phone.PhoneIntents
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The phone's alarm clock wakes Eagle at the planned minute (exact when Android allows it, otherwise as close as
 * the phone permits); the receiver hands the run to WorkManager. Plans are rebuilt when the phone restarts and
 * whenever Eagle opens, so a missed run never ends a daily task.
 */
class ScheduledWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    enum class AlarmRegistration { EXACT, INEXACT, CANCELLED }
    class Alarm : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, "android.intent.action.MY_PACKAGE_REPLACED",
                    Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)) {  // restart, update, new time zone or clock
                planAll(context); return
            }
            val id = intent.getStringExtra(ID) ?: return
            // Memory key unavailable right now: never a crash — the background job retries until the reminder can be read.
            val e = runCatching { store(context).get(id) }.getOrElse { WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id",
                ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ScheduledWorker>().setInputData(workDataOf(ID to id)).build()); return }
                ?.takeIf { it.enabled } ?: return
            if (!e.daily) {
                // Post directly; only a storage failure needs WorkManager recovery, not normal reminder delivery.
                if (runCatching { remind(context, e) }.isFailure)
                    WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id", ExistingWorkPolicy.KEEP,
                        OneTimeWorkRequestBuilder<ScheduledWorker>().setInputData(workDataOf(ID to id)).build())
                return
            }
            val work = OneTimeWorkRequestBuilder<ScheduledWorker>().setInputData(workDataOf(ID to id))
            if (android.os.Build.VERSION.SDK_INT >= 31) work.setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id", ExistingWorkPolicy.KEEP, work.build())
        }
    }

    companion object {
        private const val ID = "schedule_id"
        private const val CHANNEL = "eagle_reminders"

        fun store(context: Context) = ScheduleStore(File(context.filesDir, "schedules.json")).also { org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context) }

        fun remind(context: Context, e: ScheduleStore.Entry) {
            // Recheck persisted state under the store lock: a cancelled or already handled reminder must not post again.
            store(context).update(e.id) { current ->
                if (!current.enabled || current.daily) current else {
                    val posted = runCatching { notify(context, current.id, "تذكير / Reminder", current.text) }
                    current.copy(enabled = false, lastRun = LocalDateTime.now().toString().take(16),
                        missed = posted.getOrDefault(false).not(),
                        lastStatus = when {
                            posted.isFailure -> "notification_failed"
                            posted.getOrDefault(false) -> "notification_post_requested"
                            else -> "not_shown"
                        })
                }
            }
        }

        /** Pure: the line he reads for a reminder that could not be shown. */
        fun missedLine(e: ScheduleStore.Entry) = "⏰ " + e.lastRun.replace('T', ' ') + " — " + e.text +
            (if (e.daily && e.lastResult.isNotBlank()) ":\n" + e.lastResult.take(1500) else "")

        /**
         * Reminders that could not be shown (notifications off or blocked). They stay until he says he has seen them
         * ([acknowledge]) — never cleared just because they were put on screen once.
         */
        fun missed(context: Context): List<ScheduleStore.Entry> = runCatching { store(context).all().filter { it.missed } }.getOrDefault(emptyList())

        fun acknowledge(context: Context, ids: List<String>) = runCatching { store(context).let { s -> ids.forEach { id -> s.update(id) { it.copy(missed = false) } } } }

        /** Pure: when an entry should run next (null = switched off or unreadable). */
        fun nextRun(e: ScheduleStore.Entry, now: LocalDateTime): LocalDateTime? = when {
            !e.enabled -> null
            e.retryAt.isNotEmpty() && runCatching { LocalDateTime.parse(e.retryAt) }.getOrNull()?.isAfter(now) == true -> LocalDateTime.parse(e.retryAt)
            e.daily -> ScheduleStore.timeOfDay(e.time)?.let { ScheduleStore.nextOn(now, it, ScheduleStore.daySet(e.days)) }
            else -> runCatching { LocalDateTime.parse(e.time) }.getOrNull()
        }

        /** Pure: a stable alarm number per entry (its 8-hex id), so two entries never replace each other's alarm. */
        fun requestCode(id: String): Int = runCatching { id.toLong(16).toInt() }.getOrElse { id.hashCode() }

        private fun pending(context: Context, id: String) = PendingIntent.getBroadcast(context, requestCode(id),
            Intent(context, Alarm::class.java).putExtra(ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun plan(context: Context, e: ScheduleStore.Entry, now: LocalDateTime = LocalDateTime.now()): AlarmRegistration {
            val alarms = checkNotNull(context.getSystemService(AlarmManager::class.java)) { "AlarmManager unavailable" }
            val operation = pending(context, e.id)
            val at = nextRun(e, now) ?: run { alarms.cancel(operation); return AlarmRegistration.CANCELLED }
            val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val exact = android.os.Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
            if (exact) {
                try {
                    alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, operation)
                    return AlarmRegistration.EXACT
                } catch (_: SecurityException) {
                    // Permission may have been revoked between the check and registration.
                }
            }
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, operation)
            return AlarmRegistration.INEXACT
        }

        /** Re-plans every switched-on entry; a one-time reminder whose minute passed while the phone was off fires now. */
        fun planAll(context: Context) = runCatching {
            val now = LocalDateTime.now()
            val wm = WorkManager.getInstance(context)
            store(context).all().forEach { wm.cancelUniqueWork("eagle-schedule-" + it.id) }  // jobs of the first version
            store(context).all().filter { it.enabled }.forEach { plan(context, it, now) }
        }

        fun notificationBlockReason(context: Context): String? {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return "NOTIFICATION_SERVICE_UNAVAILABLE"
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                return "POST_NOTIFICATIONS_DENIED"
            if (!manager.areNotificationsEnabled()) return "NOTIFICATIONS_DISABLED"
            if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
                return "REMINDER_CHANNEL_DISABLED"
            return null
        }

        fun notificationsAllowed(context: Context): Boolean = notificationBlockReason(context) == null

        fun notify(context: Context, id: String, title: String, text: String): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle reminders", NotificationManager.IMPORTANCE_HIGH))
            if (!notificationsAllowed(context)) return false
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(title).setContentText(text.take(200))
                .setStyle(Notification.BigTextStyle().bigText(text.take(3000))).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)  // the lock screen shows only "Eagle", not the text
                .setPublicVersion(Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle("Eagle").setContentText("تذكير / Reminder").build())
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                builder.setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE))
            }
            manager.notify(id.hashCode() and Int.MAX_VALUE, builder.build())
            return true
        }
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString(ID) ?: return Result.success()
        val ctx = applicationContext
        org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(ctx)  // the owner's saved Stop counts here too
        val s = store(ctx)
        // Key unavailable right now: try again later (WorkManager back-off); the reminder is kept, not dropped.
        val e = try { s.get(id) } catch (d: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { return Result.retry() }
            ?.takeIf { it.enabled } ?: return Result.success()
        val stamp = LocalDateTime.now().toString().take(16)
        if (!e.daily) { remind(ctx, e); return Result.success() }
        if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) {  // the owner's Stop holds until he resumes
            s.update(e.id) { it.copy(lastRun = stamp, lastStatus = "skipped_stopped", retryAt = "") }
            notify(ctx, e.id, "Eagle — " + e.text.take(60), "لم تُنفَّذ المهمة اليوم لأن Eagle موقوف (Stop). ليعود: اكتب له «فعّل الخدمة» أو اضغط مطولاً على ▶.\n" +
                "Not run today: Eagle is stopped. To resume, write «فعّل الخدمة» to Eagle or long-press ▶.")
            s.get(e.id)?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) }
            return Result.success()
        }
        try {
            var failed = false
            val answer = try {
                val memory = MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }
                org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { turn ->   // C5: verdicts owned from run through reply
                    val reply = kotlinx.coroutines.withContext(PhoneIntents.Unattended) {
                        org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, DenyAllAuthorizations(), e.text, emptyList(), turn)
                    }
                    org.ecangi.agent.cleanv2.ChatTurn.reply(reply, AnswerSourceFlow(), { "تعذّر الرد ($it)" }, question = e.text).message.content
                }
            } catch (c: CancellationException) { return Result.success() }  // the owner pressed Stop: no false error notice
            catch (t: Throwable) { failed = true; "تعذّر تنفيذ المهمة: " + t.javaClass.simpleName }
            val retry = failed && e.lastStatus != "retrying"  // one retry in 15 minutes (network back, model back)
            val shown = if (retry) true else notify(ctx, e.id, "Eagle — " + e.text.take(60), answer)
            s.update(e.id) { it.copy(lastRun = stamp, lastResult = answer.take(4000), missed = it.missed || !shown,
                lastStatus = when { retry -> "retrying"; failed -> "failed"; !shown -> "not_shown"; else -> "ok" },
                retryAt = if (retry) LocalDateTime.now().plusMinutes(15).toString().take(16) else "") }
        } finally {
            runCatching { s.get(e.id) }.getOrNull()?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) }  // tomorrow's run, whatever happened today
        }
        return Result.success()
    }
}
