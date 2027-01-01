package org.ecangi.agent.iaaa.schedule
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.cognitive.Proactive
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeHolds
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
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
            if (intent.action in RENEWALS) {
                planAll(context)
                Proactive.schedule(context)   // the morning note too stays at its local hour
                NoticeHolds.restore(context)  // what Android dropped at a restart comes back
                return
            }
            val id = intent.getStringExtra(ID) ?: return
            val receivedAt = Instant.now().toString()
            trace(id, "alarm_received", receivedAt)
            val meant = Meant(id, intent.getStringExtra(OCCASION).orEmpty())
            // Storage failures must be visible and recoverable, not swallowed.
            val e = runCatching { store(context).get(id) }
                .getOrElse {
                    return recovery(context, meant, receivedAt, "storage_read_failed:" + it.javaClass.simpleName)
                }
            if (e == null || !e.runnable) {
                trace(id, "alarm_ignored", if (e == null) "entry_missing" else "disabled")
                return
            }
            if (stale(context, e, meant.occasion)) return
            if (!e.daily) {
                runCatching { remind(context, e, "alarm", receivedAt) }.onFailure {
                    recovery(context, meant, receivedAt, "delivery_state_failed:" + it.javaClass.simpleName)
                }
                return
            }
            run(context, id, meant.occasion)
        }
    }
    /** An alarm or a recovery is for one occasion of one entry. */
    private data class Meant(val id: String, val occasion: String)
    companion object {
        private const val OCCASION = "schedule_occasion"
        private const val ID = "schedule_id"
        /** A restart, an update, a new time zone or clock, or his permission for exact alarms given back. */
        private val RENEWALS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED")
        private const val RECEIVED_AT = "alarm_received_at"
        private const val MINUTE_STAMP_LENGTH = 16
        private const val NOTIFICATION_TITLE_LIMIT = 60
        private const val DAILY_RESULT_LIMIT = 4000
        private const val DAILY_RETRY_MINUTES = 15L
        private const val DAILY_MISSED_LIMIT = 1500
        private const val REMINDER_MISSED_LIMIT = 160
        private const val SCHEDULE_ID_RADIX = 16
        /** Local, content-free diagnostics: no reminder text, user data, or secrets in logcat. */
        internal fun trace(id: String, stage: String, detail: String) {
            android.util.Log.i("EagleReminder", "id=$id stage=$stage detail=$detail")
        }
        /** Left over from an occasion that is over, moved or not yet due: nothing is said, the right alarm is set. */
        private fun stale(context: Context, e: ScheduleStore.Entry, occasion: String): Boolean {
            if (Occasions.rings(e, occasion, ZonedDateTime.now())) return false
            trace(e.id, "alarm_ignored", "stale_occasion")
            runCatching { plan(context, e) }
                .onFailure { trace(e.id, "replan_failed", it.javaClass.simpleName); ReplanWorker.later(context) }
            return true
        }
        private fun recovery(context: Context, meant: Meant, receivedAt: String, reason: String) {
            val id = meant.id
            trace(id, "recovery_requested", reason)
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork("eagle-schedule-run-$id",
                    ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ScheduledWorker>()
                        .setInputData(workDataOf(ID to id, RECEIVED_AT to receivedAt,
                            OCCASION to meant.occasion)).build())
            }.onFailure { trace(id, "recovery_enqueue_failed", it.javaClass.simpleName) }
        }
        fun store(context: Context) = ScheduleStore(File(context.filesDir, "schedules.json")).also { org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context) }
        fun remind(context: Context, e: ScheduleStore.Entry, path: String = "direct", receivedAt: String = "") =
            ReminderDelivery.remind(context, e, path, receivedAt)
        /** Pure: the line he reads for a reminder that could not be shown. */
        fun missedLine(e: ScheduleStore.Entry) = "⏰ " + (org.ecangi.agent.cleanv2.components.ApprovalWords.moment(e.lastRun) ?: e.lastRun) + " — " + e.text +
            (if (e.lastResult.isNotBlank()) ":\n" + e.lastResult.take(if (e.daily) DAILY_MISSED_LIMIT else REMINDER_MISSED_LIMIT) else "")
        /**
         * Reminders that could not be shown (notifications off or blocked). They stay until he says he has seen them
         * ([acknowledge]) — never cleared just because they were put on screen once.
         */
        fun missed(context: Context): List<ScheduleStore.Entry> = runCatching { store(context).all().filter { it.missed } }.getOrDefault(emptyList())
        fun acknowledge(context: Context, snapshots: List<ScheduleStore.Entry>) = runCatching {
            val s = store(context)
            snapshots.forEach { seen -> s.update(seen.id) { if (it.acknowledges(seen)) it.clearMiss() else it } }
        }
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
        private fun pending(context: Context, id: String, occasion: String) =
            PendingIntent.getBroadcast(context, requestCode(id),
                Intent(context, Alarm::class.java).putExtra(ID, id).putExtra(OCCASION, occasion),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** A run that has already begun ends with its cancelled entry; what it still brings is not taken either. */
        private fun ended(context: Context, e: ScheduleStore.Entry): AlarmRegistration {
            if (!e.runnable) WorkManager.getInstance(context).cancelUniqueWork("eagle-schedule-run-" + e.id)
            return AlarmRegistration.CANCELLED
        }

        fun plan(context: Context, e: ScheduleStore.Entry, now: LocalDateTime = LocalDateTime.now()): AlarmRegistration {
            val alarms = checkNotNull(context.getSystemService(AlarmManager::class.java)) { "AlarmManager unavailable" }
            val operation = pending(context, e.id, Occasions.next(e, now))
            val at = alarmInstant(e, now, ZoneId.systemDefault())
                ?: run { alarms.cancel(operation); return ended(context, e) }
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
            if (e.daily) store(context).update(e.id) { it.copy(plannedFor = nextRun(e, now)?.toString().orEmpty()) }
            else {
                val notificationState = runCatching {
                    val channel = Notices.channel(context, NoticeKind.REMINDER)
                    notificationBlockReason(context) ?: "ENABLED_IMPORTANCE_" + (context.getSystemService(
                        NotificationManager::class.java)?.getNotificationChannel(channel)?.importance ?: "UNKNOWN")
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
        fun planAll(context: Context): kotlin.Result<Int> =
            replan(context).also { if (it.getOrDefault(1) > 0) ReplanWorker.later(context) }

        /** How many entries could not be planned; a failure when the schedule itself could not be read. */
        internal fun replan(context: Context): kotlin.Result<Int> = runCatching {
            val now = LocalDateTime.now()
            val wm = WorkManager.getInstance(context)
            store(context).all().forEach { wm.cancelUniqueWork("eagle-schedule-" + it.id) }  // jobs of the first version
            ReminderLinks.sweep(context)
            store(context).all().filter { it.runnable }.count { e ->
                runCatching { DailyCatchUp.settle(context, e, now); plan(context, e, now) }.onFailure { failure ->
                    val detail = "ALARM_REGISTRATION_FAILED:" + failure.javaClass.simpleName
                    trace(e.id, "replan_failed", detail)
                    if (!e.daily) runCatching {
                        store(context).update(e.id) {
                            it.copy(lastStatus = "registration_failed", alarmRegistration = "failed",
                                alarmRegisteredAt = Instant.now().toString(), registrationDetail = detail)
                        }
                    }.onFailure { trace(e.id, "replan_evidence_failed", it.javaClass.simpleName) }
                }.isFailure
            }
        }.onFailure { trace("-", "plan_all_failed", it.javaClass.simpleName) }

        fun notificationBlockReason(context: Context): String? = Notices.blocked(context, NoticeKind.REMINDER)

        /** The answer of a daily task, or why it did not run. */
        private fun answer(context: Context, e: ScheduleStore.Entry, text: String, occasion: String): Boolean =
            Notices.post(context, Notice(NoticeKind.DAILY, ReminderActions.key(e.id),
                "Eagle — " + e.text.take(NOTIFICATION_TITLE_LIMIT), text, NoticePlace.REMINDER, e.id,
                ReminderActions.noticeId(e.id), occasion)).outcome != NoticeOutcome.BLOCKED

        /** Puts today's run in the queue once, however many times it is asked for. */
        internal fun run(context: Context, id: String, occasion: String) {
            val work = OneTimeWorkRequestBuilder<ScheduledWorker>()
                .setInputData(workDataOf(ID to id, OCCASION to occasion))
                .addTag(ScheduleModule.TAG)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                work.setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(context)
                .enqueueUniqueWork("eagle-schedule-run-$id", ExistingWorkPolicy.KEEP, work.build())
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
        if (stale(ctx, e, inputData.getString(OCCASION).orEmpty())) return Result.success()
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
                answer(ctx, e, DailyWork.STOP_NOTICE, stamp)
            s.get(e.id)?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) }
            return Result.success()
        }
        try {
            var failed = false
            val answer = try {
                val absent = org.ecangi.agent.iaaa.waiting.WaitForHim(org.ecangi.agent.iaaa.waiting.WaitingActions.of(ctx))
                val memory = MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }
                org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { turn ->   // C5: verdicts owned from run through reply
                    val reply = DailyWork.whileOn(permit, { DailyWork.wanted(s, e) }) {
                        org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, absent, e.text, emptyList(), turn)
                    }
                    org.ecangi.agent.cleanv2.ChatTurn.reply(reply, AnswerSourceFlow(), { tr("تعذّر الرد (%s)", it) }, question = e.text).message.content +
                        if (absent.kept == 0) "" else "\n\n" + tr("ينتظر موافقتك في Eagle: %s", absent.kept)
                }
            } catch (cancelled: CancellationException) {
                trace(e.id, "worker_cancelled", cancelled.javaClass.simpleName)
                return Result.success()  // the owner pressed Stop: no false error notice
            } catch (t: Throwable) { failed = true; trace(e.id, "worker_failed", t.javaClass.simpleName); tr("تعذّر تنفيذ المهمة.") }
            if (permit?.holds() != true) return Result.success()  // switched off or stopped meanwhile: nothing is shown
            val retry = failed && e.lastStatus != "retrying"  // one retry in 15 minutes (network back, model back)
            DailyWork.publish(s, e) {
                val shown = retry || answer(ctx, e, answer, stamp)
                val status = when { retry -> "retrying"; failed -> "failed"; !shown -> "not_shown"; else -> "ok" }
                val outcome = answer.take(DAILY_RESULT_LIMIT)
                val retained = if (shown) it.preserveMiss() else it.recordMiss(stamp, outcome, status)
                retained.copy(lastRun = stamp, lastResult = outcome, lastStatus = status,
                retryAt = if (retry) LocalDateTime.now().plusMinutes(DAILY_RETRY_MINUTES).toString().take(MINUTE_STAMP_LENGTH) else "")
            }
        } finally {
            // Tomorrow's run, whatever happened today; if it cannot be set now, it is set a little later.
            runCatching { s.get(e.id)?.let { plan(ctx, it, LocalDateTime.now().plusMinutes(1)) } }
                .onFailure { trace(e.id, "replan_failed", it.javaClass.simpleName); ReplanWorker.later(ctx) }
        }
        return Result.success()
    }
}
