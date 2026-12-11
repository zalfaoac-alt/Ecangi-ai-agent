package org.ecangi.agent.iaaa.cognitive

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
    private const val CHANNEL = "eagle_morning"
    private const val PREFS = "eagle_proactive"

    /** Pure: the lines of the morning note, in Arabic (his language). */
    fun brief(reminders: List<ScheduleStore.Entry>, projects: List<ProjectStore.Project>, today: LocalDate): List<String> {
        val lines = mutableListOf<String>()
        reminders.filter { it.enabled }.forEach { e ->
            val at = if (!e.daily) runCatching { LocalDateTime.parse(e.time.trim()) }.getOrNull()?.takeIf { it.toLocalDate() == today }?.toLocalTime()
                else ScheduleStore.timeOfDay(e.time)?.takeIf { ScheduleStore.daySet(e.days).let { d -> d.isEmpty() || today.dayOfWeek.value in d } }
            if (at != null) lines += "⏰ " + at.toString().take(5) + " — " + e.text.take(80)
        }
        projects.filter { it.status == ProjectStore.Status.ACTIVE }.forEach { p ->
            p.entries.filter { it.kind == "action" && it.state == ProjectStore.ActionState.PLANNED }.forEach { a ->
                val due = runCatching { LocalDate.parse(a.due.trim().take(10)) }.getOrNull() ?: return@forEach
                val label = when {
                    due.isBefore(today) -> "متأخر"
                    due == today -> "اليوم"
                    due == today.plusDays(1) -> "غداً"
                    else -> return@forEach
                }
                lines += "📌 ${p.name}: ${a.text.take(80)} ($label)"
            }
        }
        return lines.sortedBy { if (it.startsWith("⏰")) 0 else 1 }
    }

    /** Pure: how long until the next morning note, so the daily work runs near [HOUR]. */
    fun delayUntilMorning(now: LocalDateTime): Duration {
        val next = now.toLocalDate().atTime(LocalTime.of(HOUR, 0)).let { if (it.isAfter(now)) it else it.plusDays(1) }
        return Duration.between(now, next)
    }

    fun schedule(context: Context) = runCatching {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("eagle-morning-note", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<Worker>(24, TimeUnit.HOURS)
                .setInitialDelay(delayUntilMorning(LocalDateTime.now()).toMinutes(), TimeUnit.MINUTES).build())
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val app = applicationContext
            val today = LocalDate.now()
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getString("sent", "") == today.toString()) return Result.success()   // once a day
            if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) return Result.success()      // the owner's Stop
            val lines = runCatching {
                brief(org.ecangi.agent.iaaa.schedule.ScheduledWorker.store(app).all(),
                    org.ecangi.agent.iaaa.projects.ProjectTools.store(app).all(), today)
            }.getOrDefault(emptyList())
            if (lines.isEmpty()) return Result.success()
            if (Build.VERSION.SDK_INT >= 33 &&
                app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
            val manager = app.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle morning note", NotificationManager.IMPORTANCE_DEFAULT))
            val open = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
                PendingIntent.getActivity(app, 7, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
            val n = Notification.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("صباح الخير — ما ينتظرك اليوم").setContentText(lines.first())
                .setStyle(Notification.BigTextStyle().bigText(lines.take(8).joinToString("\n")))
                .setContentIntent(open).setAutoCancel(true).build()
            manager.notify(7007, n)
            prefs.edit().putString("sent", today.toString()).apply()
            return Result.success()
        }
    }
}
