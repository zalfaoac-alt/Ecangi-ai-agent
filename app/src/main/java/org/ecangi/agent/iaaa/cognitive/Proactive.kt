package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.cleanv2.tr
import android.app.NotificationManager
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Brain layer 4, initiative (owner's request, Dec 11 2026): every morning Eagle looks at what he set with it — today's
 * reminders and the project actions due today, tomorrow or already late — and tells him in one notification, without
 * being asked. Read on the phone only, no model call, no cost; nothing is sent when there is nothing to say.
 */
object Proactive {
    const val HOUR = 8
    private const val ID = 7007
    private const val SHOWN = 8
    private const val PREFS = "eagle_proactive"

    /** Pure: the lines of the morning note, in the language chosen in Eagle. */
    fun brief(reminders: List<ScheduleStore.Entry>, projects: List<ProjectStore.Project>,
        today: LocalDate): List<String> {
        val lines = mutableListOf<String>()
        val clock = org.ecangi.agent.iaaa.Formats.formatter("h:mm a")
        val bells = mutableListOf<Pair<java.time.LocalTime, String>>()
        reminders.filter { it.enabled }.forEach { e ->
            val at = if (!e.daily) runCatching { LocalDateTime.parse(e.time.trim()) }.getOrNull()?.takeIf {
                it.toLocalDate() == today }?.toLocalTime()
                else ScheduleStore.timeOfDay(e.time)?.takeIf {
                    ScheduleStore.daySet(e.days).let { d -> d.isEmpty() || today.dayOfWeek.value in d } }
            if (at != null) bells += at to "⏰ " + at.format(clock) + " — " + e.text.take(80)
        }
        bells.sortedBy { it.first }.mapTo(lines) { it.second }
        projects.filter { it.status == ProjectStore.Status.ACTIVE }.forEach { p ->
            p.entries.filter { it.kind == "action" && it.state == ProjectStore.ActionState.PLANNED }.forEach { a ->
                val due = runCatching { LocalDate.parse(a.due.trim().take(10)) }.getOrNull() ?: return@forEach
                val label = dueWord(due, today) ?: return@forEach
                lines += "📌 ${p.name}: ${a.text.take(80)} ($label)"
            }
        }
        return lines.sortedBy { if (it.startsWith("⏰")) 0 else 1 }
    }

    /** Late, today or tomorrow; what is further away does not belong in the morning note. */
    private fun dueWord(due: LocalDate, today: LocalDate): String? = when {
        due.isBefore(today) -> tr("متأخر")
        due == today -> tr("اليوم")
        due == today.plusDays(1) -> tr("غداً")
        else -> null
    }

    /** Pure: how long until the next morning note, so the daily work runs near [HOUR]. */
    fun delayUntilMorning(now: LocalDateTime): Duration {
        val next = now.toLocalDate().atTime(LocalTime.of(HOUR, 0)).let { if (it.isAfter(now)) it else it.plusDays(1) }
        return Duration.between(now, next)
    }

    /**
     * One run per morning, re-aimed at [HOUR] local time each day (GPT L4-AUD-06): a fixed 24-hour period drifted
     * after a
     * time-zone change or a late run. Android may still delay background work (Doze); the note is then late, never
     * claimed as on time. [replace] = app start re-aims it; the worker itself appends the next one.
     */
    fun schedule(context: Context, replace: Boolean = true) = runCatching {
        WorkManager.getInstance(context).enqueueUniqueWork("eagle-morning-note",
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<Worker>()
                .setInitialDelay(delayUntilMorning(LocalDateTime.now()).toMinutes().coerceAtLeast(1), TimeUnit.MINUTES)
                    .build())
    }

    /** Pure (GPT L4-AUD-07): a note can reach him only if the app's notifications and its channel are both on. */
    fun deliverable(appNotificationsOn: Boolean, channelImportance: Int?): Boolean =
        appNotificationsOn && channelImportance != NotificationManager.IMPORTANCE_NONE

    /** What waits for him now, read afresh: the notice of this morning may be old by the time he taps it. */
    fun today(context: Context): List<String> = brief(
        org.ecangi.agent.iaaa.schedule.ScheduledWorker.store(context).all(),
        org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all(), LocalDate.now())

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val app = applicationContext
            schedule(app, replace = false)   // tomorrow's run, re-aimed at 08:00 local
            val today = LocalDate.now()
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getString("sent", "") == today.toString()) return Result.success()   // once a day
            // the owner's Stop
            if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) return Result.success()
            // the written brief says it all
            if (org.ecangi.agent.iaaa.brief.Briefs.speaks(app)) return Result.success()
            val lines = runCatching { today(app) }.getOrDefault(emptyList())
            if (lines.isEmpty()) return Result.success()
            val said = Notices.post(app, Notice(NoticeKind.MORNING, "morning", tr("صباح الخير — ما ينتظرك اليوم"),
                lines.take(SHOWN).joinToString("\n"), NoticePlace.MORNING, id = ID, occasion = today.toString()))
            // Blocked is written as blocked, never as sent; switched off by him is neither.
            if (said.outcome == NoticeOutcome.BLOCKED) prefs.edit().putString("blocked", today.toString()).apply()
            if (said.delivered) prefs.edit().putString("sent", today.toString()).apply()
            return Result.success()
        }
    }
}
