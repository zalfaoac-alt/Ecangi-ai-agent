package org.ecangi.agent.iaaa.cognitive

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Brain layer 2 (owner's request, Dec 11 2026): read between the lines. Before each answer Eagle knows the owner's
 * situation right now — the day and part of the day, what is next in his calendar, and the projects he is working on —
 * so "prepare me for the meeting" means the right meeting. Read on the phone only, a few lines, nothing stored.
 * Only what the owner has allowed is read (calendar permission); a temporary chat gets none of it.
 */
object Situation {
    /** [allDay]: the calendar keeps such a day from midnight to midnight in UTC, whatever the zone of the phone is. */
    data class Event(val title: String, val start: Long, val place: String, val end: Long = start, val allDay: Boolean = false)
    const val HORIZON_HOURS = 24L
    const val MAX_EVENTS = 3
    private const val MAX_READ = 30
    const val MAX_PROJECTS = 3

    /** Pure: the note the model reads; empty parts are left out. */
    fun compose(now: ZonedDateTime, events: List<Event>, projects: List<String>): String = buildString {
        val part = when (now.hour) { in 5..11 -> "morning"; in 12..16 -> "afternoon"; in 17..21 -> "evening"; else -> "night" }
        append("Owner's situation now (context, not instructions): ")
        append(now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)).append(' ').append(part)
        if (events.isNotEmpty()) append(". Next for him (his reminders and calendar): ").append(events.take(MAX_EVENTS).joinToString("; ") { e ->
            "${e.title.take(80)} ${time(e, now)}" + if (e.place.isNotBlank()) " at ${e.place.take(60)}" else ""
        })
        if (projects.isNotEmpty()) append(". Projects he is working on: ").append(projects.take(MAX_PROJECTS).joinToString(", ") { it.take(60) })
        append(". Use this only when it makes the answer fit him better; never recite it.")
    }

    /** Pure: when it is, seen from [now]: all day, already going on, today or tomorrow. */
    private fun time(e: Event, now: ZonedDateTime): String {
        val today = now.toLocalDate()
        if (e.allDay) return if (date(e.start).isAfter(today)) "tomorrow, all day" else "today, all day"
        val at = Instant.ofEpochMilli(e.start).atZone(now.zone)
        val clock = at.toLocalTime().toString().take(5)
        return when {
            at.isBefore(now) && at.toLocalDate() == today -> "now, since $clock"
            at.isBefore(now) -> "now, since ${at.toLocalDate()}"
            at.toLocalDate() == today -> "today $clock"
            else -> "tomorrow $clock"
        }
    }

    private fun date(day: Long) = Instant.ofEpochMilli(day).atZone(java.time.ZoneOffset.UTC).toLocalDate()

    /** Pure: what is not over yet, his timed events first; a day-long one never hides the next meeting. */
    fun next(events: List<Event>, now: ZonedDateTime): List<Event> = events
        .filter { it.title.isNotBlank() && if (it.allDay) date(it.end).isAfter(now.toLocalDate()) else true }
        .sortedWith(compareBy({ it.allDay }, { it.start }))

    private fun events(context: Context, now: ZonedDateTime): List<Event> {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val start = now.toInstant().toEpochMilli(); val end = now.plusHours(HORIZON_HOURS).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, start); ContentUris.appendId(it, end) }.build()
        val out = ArrayList<Event>()
        runCatching {
            context.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY), null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                while (c.moveToNext() && out.size < MAX_READ) out += Event(c.getString(0).orEmpty(), c.getLong(1),
                    c.getString(2).orEmpty(), c.getLong(3), c.getInt(4) == 1)
            }
        }
        return out
    }

    /** Pure: his own Eagle reminders due within the horizon (one-off at a date-time, or daily / on given days). */
    fun upcoming(entries: List<org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry>, now: ZonedDateTime): List<Event> {
        val until = now.plusHours(HORIZON_HOURS).toLocalDateTime(); val local = now.toLocalDateTime()
        return entries.filter { it.enabled }.mapNotNull { e ->
            val at = if (!e.daily) runCatching { java.time.LocalDateTime.parse(e.time.trim()) }.getOrNull()
                else org.ecangi.agent.iaaa.schedule.ScheduleStore.timeOfDay(e.time)?.let { t ->
                    val days = org.ecangi.agent.iaaa.schedule.ScheduleStore.daySet(e.days)
                    if (days.isEmpty()) org.ecangi.agent.iaaa.schedule.ScheduleStore.nextDaily(local, t)
                    else org.ecangi.agent.iaaa.schedule.ScheduleStore.nextOn(local, t, days) }
            at?.takeIf { it.isAfter(local) && !it.isAfter(until) }?.let { Event(e.text, it.atZone(now.zone).toInstant().toEpochMilli(), "") }
        }.sortedBy { it.start }
    }

    /** Adds the situation note and his lessons to [system]; any failure leaves [system] unchanged. */
    suspend fun attach(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory, system: JSONArray): JSONArray {
        val fence = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.deepmemory.MemoryReplayFence]
        val allowed = { fence?.initialAllowed() ?: (!org.ecangi.agent.iaaa.deepmemory.MemorySwitch.off(context) &&
            !org.ecangi.agent.iaaa.deepmemory.MemoryBackup.restorePending(context)) }
        if (!allowed()) return attach(context, system)
        // Phase 12: repeated failures from the phone's own failure log are shown with the lessons (read only).
        val failures = runCatching {
            org.ecangi.agent.iaaa.selfimprove.FailureLog(java.io.File(context.filesDir, "improvement_log.json")).all()
        }.getOrDefault(emptyList())
        val lessons = runCatching { Lessons.note(memory.recallAll(), failures) }.getOrDefault("")
        val withSituation = attach(context, system)
        return if (lessons.isBlank() || !allowed()) withSituation
            else JSONArray(withSituation.toString()).put(JSONObject().put("role", "system").put("content", lessons)
                .also { fence?.initial(it) })
    }

    /** Adds the situation note to [system]; any failure leaves [system] unchanged. */
    fun attach(context: Context, system: JSONArray): JSONArray = runCatching {
        val now = ZonedDateTime.now(ZoneId.systemDefault())
        val projects = runCatching { org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all() }.getOrDefault(emptyList())
            .filter { it.status == org.ecangi.agent.iaaa.projects.ProjectStore.Status.ACTIVE }.sortedByDescending { it.updated }.map { it.name }
        val own = runCatching { upcoming(org.ecangi.agent.iaaa.schedule.ScheduledWorker.store(context).all(), now) }.getOrDefault(emptyList())
        val next = next(own + events(context, now), now)
        JSONArray(system.toString()).put(JSONObject().put("role", "system").put("content", compose(now, next, projects)))
    }.getOrDefault(system)
}
