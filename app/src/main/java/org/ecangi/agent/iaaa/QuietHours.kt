package org.ecangi.agent.iaaa

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import org.ecangi.agent.cleanv2.tr
import java.util.Calendar

/**
 * Owner-chosen quiet hours: while they last, Eagle's own notices (morning brief, radar, long-task results) arrive on a
 * silent channel — still delivered, never lost. Reminders and alarms the owner asked for are never silenced, and
 * approval requests are not notifications at all.
 */
object QuietHours {
    private const val PREFS = "eagle_quiet_hours"
    private const val KEY = "preset"
    private const val SUFFIX = "_quiet"
    private const val MINUTES_PER_HOUR = 60
    private const val HOURS_PER_DAY = 24
    private const val DAY_MINUTES = HOURS_PER_DAY * MINUTES_PER_HOUR
    private const val NIGHT_START = 22
    private const val NIGHT_END = 7
    private const val LATE_START = 23
    private const val LATE_END = 6
    private const val MORNING_END = 8

    /** Index 0 is off; the others are start hour to end hour. */
    val PRESETS: List<Pair<Int, Int>?> =
        listOf(null, NIGHT_START to NIGHT_END, LATE_START to LATE_END, 0 to MORNING_END)

    /** Pure: the preset after [index] (wraps to off). */
    fun next(index: Int): Int = (index.coerceIn(0, PRESETS.size - 1) + 1) % PRESETS.size

    /** Pure: is [minuteOfDay] inside the window, which may run past midnight. */
    fun inWindow(minuteOfDay: Int, startHour: Int, endHour: Int): Boolean {
        val start = startHour * MINUTES_PER_HOUR
        val end = endHour * MINUTES_PER_HOUR
        val minute = ((minuteOfDay % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
        return if (start <= end) minute in start until end else minute >= start || minute < end
    }

    /** Pure: is quiet time on for [index] at [minuteOfDay]. */
    fun quietAt(index: Int, minuteOfDay: Int): Boolean =
        PRESETS.getOrNull(index)?.let { (from, to) -> inWindow(minuteOfDay, from, to) } ?: false

    /** A full hour in the clock he chose. */
    fun hour(of: Int): String = java.time.LocalTime.of(of, 0).format(Formats.formatter("h:mm a"))

    /** Pure: menu title in the owner's language. */
    fun title(lang: String, index: Int): String {
        val head = when (lang) { "ar" -> "ساعات الهدوء"; "fr" -> "Heures calmes"; else -> "Quiet hours" }
        val value = PRESETS.getOrNull(index)?.let { (from, to) -> hour(from) + " – " + hour(to) }
            ?: when (lang) { "ar" -> "متوقفة"; "fr" -> "désactivées"; else -> "off" }
        return "$head: $value"
    }

    fun preset(context: Context): Int =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, 0)
            .coerceIn(0, PRESETS.size - 1)

    fun set(context: Context, index: Int) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY, index.coerceIn(0, PRESETS.size - 1)).apply()
    }

    private fun nowMinute(): Int =
        Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * MINUTES_PER_HOUR + it.get(Calendar.MINUTE) }

    /** Is quiet time on at this minute? */
    fun now(context: Context): Boolean = quietAt(preset(context), nowMinute())

    fun twin(base: String): String = base + SUFFIX

    /** The silent twin of the channel [base], created on first use. */
    fun silent(context: Context, base: String): String {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return base
        val loud = manager.getNotificationChannel(base)
        manager.createNotificationChannel(NotificationChannel(twin(base), tr("%s (بلا صوت)", loud?.name ?: "Eagle"),
            NotificationManager.IMPORTANCE_LOW).apply { group = loud?.group })
        return twin(base)
    }
}
