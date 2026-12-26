package org.ecangi.agent.iaaa.schedule
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
/**
 * The phone's alarm clock wakes Eagle at the planned minute (exact when Android allows it, otherwise as close as
 * the phone permits); one-time reminders post directly from the receiver. Only daily work and recovery use
 * WorkManager. Plans are rebuilt when the phone restarts and whenever Eagle opens, so a missed run ends no daily task.
 */
class ScheduledWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    enum class AlarmRegistration { EXACT, INEXACT, CANCELLED }
    class Alarm : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.hasExtra(SelfCheckBoundary.AUDIT_ID)) return
            if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, "android.intent.action.MY_PACKAGE_REPLACED",
                    Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)) {  // restart, update, new time zone or clock
                planAll(context); return
            }
            val id = intent.getStringExtra(ID) ?: return
            val receivedAt = Instant.now().toString()
            trace(id, "alarm_received", receivedAt)
            // Storage failures must be visible and recoverable, not swallowed.
            val e = runCatching { store(context).get(id) }.getOrElse {
                recovery(context, id, receivedAt, "storage_read_failed:" + it.javaClass.simpleName); return
            }
            if (e == null || !e.runnable) {
                trace(id, "alarm_ignored", if (e == null) "entry_missing" else "disabled")
                return
            }
            if (!e.daily) {
                runCatching { remind(context, e, "alarm", receivedAt) }.onFailure {
                    recovery(context, id, receivedAt, "delivery_state_failed:" + it.javaClass.simpleName)
                }
                return
            }
            val work = OneTimeWorkRequestBuilder<ScheduledWorker>().setInputData(workDataOf(ID to id))
                .addTag(ScheduleModule.TAG)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) work.setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id", ExistingWorkPolicy.KEEP, work.build())
        }
    }
    companion object {
        private const val ID = "schedule_id"
        private const val RECEIVED_AT = "alarm_received_at"
        private const val CHANNEL = "eagle_reminders"
        private const val MINUTE_STAMP_LENGTH = 16
        private const val NOTIFICATION_TITLE_LIMIT = 60
        private const val NOTIFICATION_PREVIEW_LIMIT = 200
        private const val NOTIFICATION_BODY_LIMIT = 3000
        private const val DAILY_RESULT_LIMIT = 4000
        private const val DAILY_RETRY_MINUTES = 15L
        private const val DAILY_MISSED_LIMIT = 1500
        private const val REMINDER_MISSED_LIMIT = 160
        private const val SCHEDULE_ID_RADIX = 16
        /** Local, content-free diagnostics: no reminder text, user data, or secrets in logcat. */
        private fun trace(id: String, stage: String, detail: String) {
            android.util.Log.i("EagleReminder", "id=$id stage=$stage detail=$detail")
        }
        private fun recovery(context: Context, id: String, receivedAt: String, reason: String) {
            trace(id, "recovery_requested", reason)
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id",
                    ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ScheduledWorker>()
                        .setInputData(workDataOf(ID to id, RECEIVED_AT to receivedAt)).build())
            }.onFailure { trace(id, "recovery_enqueue_failed", it.javaClass.simpleName) }
        }
        fun store(context: Context) = ScheduleStore(File(context.filesDir, "schedules.json")).also { org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context) }
        fun remind(context: Context, e: ScheduleStore.Entry, path: String = "direct", receivedAt: String = "") {
            val s = store(context)
            // Preserve the received stage before asking Android to post, so an interrupted attempt is distinguishable.
            val accepted = s.update(e.id) { current ->
                if (!current.runnable || current.daily) current else current.copy(
                    alarmReceivedAt = current.alarmReceivedAt.ifBlank { receivedAt }, deliveryPath = path,
                    lastStatus = "notification_pending")
            } ?: return
            if (!accepted.runnable || accepted.daily) return
            // Recheck under the lock after recording the stage: cancellation still wins.
            s.update(e.id) { current ->
                if (!current.runnable || current.daily) current else {
                    val outcome = try {
                        notificationBlockReason(context)
                            ?: if (notify(context, current.id, tr("تذكير"), current.text, again = true))
                            "NOTIFICATION_POST_REQUESTED"
                        else notificationBlockReason(context) ?: "NOTIFICATION_POST_NOT_ACCEPTED"
                    } catch (ex: Exception) {
                        "NOTIFICATION_POST_FAILED:" + ex.javaClass.simpleName
                    }
                    trace(current.id, "notification", outcome)
                    val posted = outcome == "NOTIFICATION_POST_REQUESTED"
                    current.copy(enabled = false, lastRun = LocalDateTime.now().toString().take(MINUTE_STAMP_LENGTH),
                        missed = !posted, lastResult = outcome,
                        lastStatus = when {
                            outcome.startsWith("NOTIFICATION_POST_FAILED:") -> "notification_failed"
                            posted -> "notification_post_requested"
                            else -> "not_shown"
                        })
                }
            }
        }
        /** Pure: the line he reads for a reminder that could not be shown. */
        fun missedLine(e: ScheduleStore.Entry) = "⏰ " + e.lastRun.replace('T', ' ') + " — " + e.text +
            (if (e.lastResult.isNotBlank()) ":\n" + e.lastResult.take(if (e.daily) DAILY_MISSED_LIMIT else REMINDER_MISSED_LIMIT) else "")
        /**
         * Reminders that could not be shown (notifications off or blocked). They stay until he says he has seen them
         * ([acknowledge]) — never cleared just because they were put on screen once.
         */
        fun missed(context: Context): List<ScheduleStore.Entry> = runCatching { store(context).all().filter { it.missed } }.getOrDefault(emptyList())
        fun acknowledge(context: Context, ids: List<String>) = runCatching { store(context).let { s -> ids.forEach { id -> s.update(id) { it.copy(missed = false) } } } }
        /** Pure: when an entry should run next (null = switched off or unreadable). */
        fun nextRun(e: ScheduleStore.Entry, now: LocalDateTime): LocalDateTime? = when {
            !e.runnable -> null
            e.retryAt.isNotEmpty() && runCatching { LocalDateTime.parse(e.retryAt) }.getOrNull()?.isAfter(now) == true -> LocalDateTime.parse(e.retryAt)
            e.daily -> ScheduleStore.timeOfDay(e.time)?.let { ScheduleStore.nextOn(now, it, ScheduleStore.daySet(e.days)) }
            else -> runCatching { LocalDateTime.parse(e.time) }.getOrNull()
        }
        internal fun alarmInstant(e: ScheduleStore.Entry, now: LocalDateTime, zone: ZoneId): Instant? = when {
            !e.runnable -> null
            e.pinnedInstant != null -> e.pinnedInstant
            else -> nextRun(e, now)?.atZone(zone)?.toInstant()
        }
        /** Pure: a stable alarm number per entry (its 8-hex id), so two entries never replace each other's alarm. */
        fun requestCode(id: String): Int = runCatching { id.toLong(SCHEDULE_ID_RADIX).toInt() }.getOrElse { id.hashCode() }
        private fun pending(context: Context, id: String) = PendingIntent.getBroadcast(context, requestCode(id),
            Intent(context, Alarm::class.java).putExtra(ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun plan(context: Context, e: ScheduleStore.Entry, now: LocalDateTime = LocalDateTime.now()): AlarmRegistration {
            val alarms = checkNotNull(context.getSystemService(AlarmManager::class.java)) { "AlarmManager unavailable" }
            val operation = pending(context, e.id)
            val at = alarmInstant(e, now, ZoneId.systemDefault())
                ?: run { alarms.cancel(operation); return AlarmRegistration.CANCELLED }
            val millis = at.toEpochMilli()
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
            var detail = if (exact) "exact" else "EXACT_ALARM_ACCESS_UNAVAILABLE"
            val registered = if (exact) {
                try {
                    alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, operation)
                    AlarmRegistration.EXACT
                } catch (_: SecurityException) {
                    detail = "EXACT_ALARM_ACCESS_REVOKED_DURING_REGISTRATION"
                    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, operation)
                    AlarmRegistration.INEXACT
                }
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, operation)
                AlarmRegistration.INEXACT
            }
            if (!e.daily) {
                val notificationState = runCatching {
                    val manager = context.getSystemService(NotificationManager::class.java)
                    manager?.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle reminders", NotificationManager.IMPORTANCE_HIGH))
                    notificationBlockReason(context) ?: "ENABLED_IMPORTANCE_" +
                        (manager?.getNotificationChannel(CHANNEL)?.importance?.toString() ?: "UNKNOWN")
                }.getOrElse { "NOTIFICATION_PREFLIGHT_FAILED:" + it.javaClass.simpleName }
                trace(e.id, "alarm_registered", "$detail target=$millis notification=$notificationState")
                val saved = store(context).update(e.id) { current ->
                    val sameTarget = current.time == e.time && current.pinnedInstant == e.pinnedInstant
                    if (!current.runnable || current.daily || !sameTarget) current else current.copy(
                        alarmRegistration = registered.name.lowercase(java.util.Locale.ROOT),
                        alarmRegisteredAt = Instant.now().toString(), registrationDetail = detail,
                        notificationStateAtRegistration = notificationState)
                }
                check(saved != null) { "Reminder registration evidence could not be stored" }
            }
            return registered
        }

        /** Re-plans every switched-on entry; a one-time reminder whose minute passed while the phone was off fires now. */
        fun planAll(context: Context) = runCatching {
            val now = LocalDateTime.now()
            val wm = WorkManager.getInstance(context)
            store(context).all().forEach { wm.cancelUniqueWork("eagle-schedule-" + it.id) }  // jobs of the first version
            store(context).all().filter { it.runnable }.forEach { e ->
                runCatching { plan(context, e, now) }.onFailure { failure ->
                    val detail = "ALARM_REGISTRATION_FAILED:" + failure.javaClass.simpleName
                    trace(e.id, "replan_failed", detail)
                    if (!e.daily) runCatching {
                        store(context).update(e.id) { current ->
                            if (!current.runnable) current else current.copy(lastStatus = "registration_failed",
                                alarmRegistration = "failed", alarmRegisteredAt = Instant.now().toString(),
                                registrationDetail = detail)
                        }
                    }.onFailure { trace(e.id, "replan_evidence_failed", it.javaClass.simpleName) }
                }
            }
        }.onFailure { trace("-", "plan_all_failed", it.javaClass.simpleName) }

        fun notificationBlockReason(context: Context): String? {
            val manager = context.getSystemService(NotificationManager::class.java)
            val postPermissionDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            return when {
                manager == null -> "NOTIFICATION_SERVICE_UNAVAILABLE"
                postPermissionDenied -> "POST_NOTIFICATIONS_DENIED"
                !manager.areNotificationsEnabled() -> "NOTIFICATIONS_DISABLED"
                manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE ->
                    "REMINDER_CHANNEL_DISABLED"
                else -> null
            }
        }

        fun notificationsAllowed(context: Context): Boolean = notificationBlockReason(context) == null

        fun notify(context: Context, id: String, title: String, text: String, again: Boolean = false): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle reminders", NotificationManager.IMPORTANCE_HIGH))
            if (!notificationsAllowed(context)) return false
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(title).setContentText(text.take(NOTIFICATION_PREVIEW_LIMIT))
                .setStyle(Notification.BigTextStyle().bigText(text.take(NOTIFICATION_BODY_LIMIT))).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)  // the lock screen shows only "Eagle", not the text
                .setPublicVersion(Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle("Eagle").setContentText(tr("تذكير")).build())
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                builder.setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE))
            }
            if (again) ReminderActions.attach(context, builder, id)
            manager.notify(ReminderActions.noticeId(id), builder.build())
            return true
        }
    }

    override suspend fun doWork(): Result {
        if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext, inputData.getString(SelfCheckBoundary.AUDIT_ID)))
            return Result.failure(androidx.work.workDataOf("code" to SelfCheckBoundary.BLOCKED))
        val id = inputData.getString(ID) ?: return Result.success()
        val ctx = applicationContext
        org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(ctx)  // the owner's saved Stop counts here too
        val s = store(ctx)
        // Key unavailable right now: try again later (WorkManager back-off); the reminder is kept, not dropped.
        val e = try {
            s.get(id)
        } catch (failure: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            trace(id, "worker_storage_retry", failure.javaClass.simpleName)
            return Result.retry()
        }?.takeIf { it.runnable } ?: return Result.success()
        val stamp = LocalDateTime.now().toString().take(MINUTE_STAMP_LENGTH)
        if (!e.daily) {
            return try {
                remind(ctx, e, "worker_recovery", inputData.getString(RECEIVED_AT).orEmpty())
                Result.success()
            } catch (failure: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
                trace(e.id, "recovery_storage_failed", failure.javaClass.simpleName)
                Result.retry()
            }
        }
        val permit = DailyWork.permit(ctx)
        DailyWork.refusal(permit, org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get())?.let { why ->
            DailyWork.skipped(s, e.id, stamp, why)   // his Stop holds until he resumes, his switch until he turns it on
            if (why == DailyWork.SKIPPED_STOPPED)
                notify(ctx, e.id, "Eagle — " + e.text.take(NOTIFICATION_TITLE_LIMIT), DailyWork.STOP_NOTICE)
            s.get(e.id)?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) }
            return Result.success()
        }
        try {
            var failed = false
            val answer = try {
                val memory = MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }
                org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { turn ->   // C5: verdicts owned from run through reply
                    val reply = DailyWork.whileOn(permit) {
                        org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, DenyAllAuthorizations(), e.text, emptyList(), turn)
                    }
                    org.ecangi.agent.cleanv2.ChatTurn.reply(reply, AnswerSourceFlow(), { tr("تعذّر الرد (%s)", it) }, question = e.text).message.content
                }
            } catch (cancelled: CancellationException) {
                trace(e.id, "worker_cancelled", cancelled.javaClass.simpleName)
                return Result.success()  // the owner pressed Stop: no false error notice
            } catch (t: Throwable) { failed = true; tr("تعذّر تنفيذ المهمة: ") + t.javaClass.simpleName }
            if (permit?.holds() != true) return Result.success()  // switched off or stopped meanwhile: nothing is shown
            val retry = failed && e.lastStatus != "retrying"  // one retry in 15 minutes (network back, model back)
            val shown = if (retry) true else notify(ctx, e.id, "Eagle — " + e.text.take(NOTIFICATION_TITLE_LIMIT), answer)
            s.update(e.id) { it.copy(lastRun = stamp, lastResult = answer.take(DAILY_RESULT_LIMIT), missed = it.missed || !shown,
                lastStatus = when { retry -> "retrying"; failed -> "failed"; !shown -> "not_shown"; else -> "ok" },
                retryAt = if (retry) LocalDateTime.now().plusMinutes(DAILY_RETRY_MINUTES).toString().take(MINUTE_STAMP_LENGTH) else "") }
        } finally {
            runCatching { s.get(e.id) }.getOrNull()?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) }  // tomorrow's run, whatever happened today
        }
        return Result.success()
    }
}
