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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * The phone's alarm clock wakes Eagle at the planned minute (exact when Android allows it, otherwise as close as
 * the phone permits); the receiver hands the run to WorkManager. Plans are rebuilt when the phone restarts and
 * whenever Eagle opens, so a missed run never ends a daily task.
 */
class ScheduledWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    class Alarm : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, "android.intent.action.MY_PACKAGE_REPLACED",
                    Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)) {  // restart, update, new time zone or clock
                planAll(context); return
            }
            val id = intent.getStringExtra(ID) ?: return
            val retry = intent.getStringExtra(RETRY).orEmpty()
            val slot = intent.getStringExtra(DAILY_SLOT).orEmpty()
            // Memory key unavailable right now: never a crash — the background job retries until the reminder can be read.
            val e = runCatching { store(context).get(id, requireCurrent = true) }.getOrElse { WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id",
                ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ScheduledWorker>().setInputData(workDataOf(ID to id, RETRY to retry, DAILY_SLOT to slot)).build()); return }
                ?.takeIf { it.enabled } ?: return
            // A delayed broadcast must never acquire the current retry's authority by schedule ID alone.
            if (retry != e.retryToken) return
            if (!e.daily) { runCatching { remind(context, e) }; return }  // a reminder shows at once, no waiting for a background job
            val work = OneTimeWorkRequestBuilder<ScheduledWorker>().setInputData(workDataOf(ID to id, RETRY to retry, DAILY_SLOT to slot))
            if (android.os.Build.VERSION.SDK_INT >= 31) work.setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id", ExistingWorkPolicy.KEEP, work.build())
        }
    }

    companion object {
        private const val ID = "schedule_id"
        private const val RETRY = "schedule_retry_token"
        private const val DAILY_SLOT = "schedule_daily_slot"
        private const val CHANNEL = "eagle_reminders"

        fun store(context: Context) = ScheduleStore(File(context.filesDir, "schedules.json")).also { org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context) }

        fun remind(context: Context, e: ScheduleStore.Entry) {
            val shown = notify(context, e.id, "تذكير / Reminder", e.text)
            store(context).update(e.id) { it.copy(enabled = false, lastRun = LocalDateTime.now().toString().take(16), missed = !shown) }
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
        fun nextRun(e: ScheduleStore.Entry, now: LocalDateTime): LocalDateTime? {
            if (!e.enabled) return null
            return retryDue(e, now) ?: if (e.daily)
                ScheduleStore.timeOfDay(e.time)?.let { time ->
                    val last = runCatching { LocalDate.parse(e.lastDailyDate) }.getOrNull()
                    val cutoff = last?.let { maxOf(it.atTime(time), now) } ?: now
                    val days = ScheduleStore.daySet(e.days)
                    val candidate = ScheduleStore.nextOn(cutoff, time, days)
                    if (ScheduleStore.legacySlotUncertain(e, candidate)) ScheduleStore.nextOn(candidate, time, days)
                    else candidate
                }
            else runCatching { LocalDateTime.parse(e.time) }.getOrNull()
        }

        private fun retryDue(e: ScheduleStore.Entry, now: LocalDateTime): LocalDateTime? {
            val at = runCatching { LocalDateTime.parse(e.retryAt) }.getOrNull() ?: return null
            if (e.daily && e.lastStatus == "retrying" && e.retryToken.isNotBlank()) return maxOf(at, now)
            return at.takeIf { it.isAfter(now) && e.retryToken.isBlank() } // preserve legacy future alarms only
        }

        /** Pure: a stable alarm number per entry (its 8-hex id), so two entries never replace each other's alarm. */
        fun requestCode(id: String): Int = runCatching { id.toLong(16).toInt() }.getOrElse { id.hashCode() }

        private fun pending(context: Context, id: String, retry: String, slot: String, flags: Int): PendingIntent? =
            PendingIntent.getBroadcast(context, requestCode(id),
                Intent(context, Alarm::class.java).putExtra(ID, id).putExtra(RETRY, retry).putExtra(DAILY_SLOT, slot), PendingIntent.FLAG_IMMUTABLE or flags)

        fun plan(context: Context, e: ScheduleStore.Entry, now: LocalDateTime = LocalDateTime.now()) {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            val at = nextRun(e, now) ?: run {
                pending(context, e.id, "", "", PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it) }
                return
            }
            val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()  // daylight saving included
            val exact = android.os.Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
            // UPDATE_CURRENT would give old PendingIntent holders the new retry token.
            val token = e.retryToken.takeIf { retryDue(e, now) != null }.orEmpty()
            val slot = at.toString().takeIf { e.daily && retryDue(e, now) == null }.orEmpty()
            val target = requireNotNull(pending(context, e.id, token, slot, PendingIntent.FLAG_CANCEL_CURRENT))
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, target)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, target)
        }

        /** Re-plans every switched-on entry; a one-time reminder whose minute passed while the phone was off fires now. */
        fun planAll(context: Context) = runCatching {
            val now = LocalDateTime.now()
            val entries = store(context).all(requireCurrent = true)
            val wm = WorkManager.getInstance(context)
            entries.forEach { wm.cancelUniqueWork("eagle-schedule-" + it.id) }  // jobs of the first version
            entries.filter { it.enabled }.forEach { plan(context, it, now) }
        }

        fun notificationsAllowed(context: Context): Boolean =
            (android.os.Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED) && context.getSystemService(NotificationManager::class.java).let { m ->
                m.areNotificationsEnabled() && m.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE }

        fun notify(context: Context, id: String, title: String, text: String): Boolean {
            if (!notificationsAllowed(context)) return false
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle reminders", NotificationManager.IMPORTANCE_HIGH))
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
        val retryToken = inputData.getString(RETRY).orEmpty()
        val ctx = applicationContext
        ScreenPolicy.attach(ctx)  // the owner's saved Stop counts here too
        val s = store(ctx)
        // Key unavailable right now: try again later (WorkManager back-off); the reminder is kept, not dropped.
        val e = try { s.get(id, requireCurrent = true) } catch (d: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { return Result.retry() }
            ?.takeIf { it.enabled } ?: return Result.success()
        if (retryToken != e.retryToken) return Result.success()
        val stamp = LocalDateTime.now().toString().take(16)
        if (!e.daily) { remind(ctx, e); return Result.success() }
        if (retryToken.isEmpty()) {
            val now = LocalDateTime.now()
            val slot = runCatching { LocalDateTime.parse(inputData.getString(DAILY_SLOT).orEmpty()) }.getOrNull()
            val claimed = try {
                slot?.let { s.claimDaily(id, it, now) }
            } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { return Result.retry() }
            // A stale or pre-upgrade delivery lacks a live claim. Register the next slot, never infer identity.
            if (claimed == null) {
                s.get(e.id, requireCurrent = true)?.let { plan(ctx, it, now) }
                return Result.success()
            }
        }
        if (ScreenPolicy.stopped.get()) {  // the owner's Stop holds until he resumes
            s.update(e.id) { it.copy(lastRun = stamp, lastStatus = "skipped_stopped", retryAt = "", retryToken = "") }
            notify(ctx, e.id, "Eagle — " + e.text.take(60), "لم تُنفَّذ المهمة اليوم لأن Eagle موقوف (Stop). ليعود: اكتب له «فعّل الخدمة» أو اضغط مطولاً على ▶.\n" +
                "Not run today: Eagle is stopped. To resume, write «فعّل الخدمة» to Eagle or long-press ▶.")
            s.get(e.id, requireCurrent = true)?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) }
            return Result.success()
        }
        try {
            ScreenPolicy.stoppable {
                currentCoroutineContext().ensureActive()
                if (retryToken.isNotEmpty()) {
                    val claimed = s.claimRetry(id, retryToken, LocalDateTime.now()) ?: return@stoppable
                    // Register the next ordinary run as soon as the retry can no longer be replayed.
                    plan(ctx, claimed, LocalDateTime.now().plusMinutes(1))
                    currentCoroutineContext().ensureActive()
                }
                var failed = false
                var knownProviderFailure = false
                val answer = try {
                    val memory = MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }
                    val reply = kotlinx.coroutines.withContext(PhoneIntents.Unattended) {
                        org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, DenyAllAuthorizations(), e.text, emptyList())
                    }
                    org.ecangi.agent.cleanv2.ChatTurn.reply(reply, AnswerSourceFlow(), { "تعذّر الرد ($it)" }, question = e.text).message.content
                } catch (c: CancellationException) { throw c }
                catch (t: Throwable) {
                    failed = true
                    knownProviderFailure = t is ProviderFailure.Unavailable
                    "تعذّر تنفيذ المهمة: " + t.javaClass.simpleName
                }
                // Do not convert an unknown failure after an effect into a new execution.
                val retry = knownProviderFailure && retryToken.isEmpty() && e.lastStatus != "retrying"
                currentCoroutineContext().ensureActive()
                val shown = if (retry) true else notify(ctx, e.id, "Eagle — " + e.text.take(60), answer)
                s.update(e.id) { it.copy(lastRun = stamp, lastResult = answer.take(4000), missed = it.missed || !shown,
                    lastStatus = when { retry -> "retrying"; failed -> "failed"; !shown -> "not_shown"; else -> "ok" },
                    retryAt = if (retry) LocalDateTime.now().plusMinutes(15).toString().take(16) else "",
                    retryToken = if (retry) UUID.randomUUID().toString() else "") }
            }
        } catch (_: ScreenPolicy.OwnerStopped) {
            // Owner Stop is not a failed research run. The usual reschedule still runs below.
            currentCoroutineContext().ensureActive()
        } finally {
            runCatching { s.get(e.id, requireCurrent = true) }.getOrNull()?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) }  // tomorrow's run, whatever happened today
        }
        return Result.success()
    }
}
