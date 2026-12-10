package org.ecangi.agent.cleanv2

import android.content.Context

/** Owner's test (Dec 11 2026): Eagle's voice was too fast to follow. He picks slow, normal or fast; normal is calm. */
object VoiceSpeed {
    enum class Level(val rate: Float, val ar: String) { SLOW(0.7f, "بطيء"), NORMAL(0.85f, "عادي"), FAST(1.05f, "سريع") }
    private const val PREFS = "eagle_voice_speed"
    private const val KEY = "level"

    /** Pure: the stored name, or NORMAL when nothing (or something unknown) is stored. */
    fun level(stored: String?): Level = Level.values().firstOrNull { it.name == stored } ?: Level.NORMAL
    /** Pure: the level after [current] when the owner taps the menu entry. */
    fun next(current: Level): Level = Level.values()[(current.ordinal + 1) % Level.values().size]

    fun get(context: Context): Level =
        level(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
    fun rate(context: Context): Float = get(context).rate
    fun set(context: Context, level: Level) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, level.name).apply()
}
