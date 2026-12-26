package org.ecangi.agent.cleanv2

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

/**
 * Owner-adjustable text size for every Eagle screen, on top of the phone's own font size. One tap on the menu entry
 * moves to the next size; the choice is kept on this device only.
 */
object TextSize {
    private const val SMALL = 0.9f
    private const val LARGE = 1.15f
    private const val HUGE = 1.3f
    private const val SAME = 0.01f
    val LEVELS = listOf(SMALL, 1.0f, LARGE, HUGE)
    private const val PREFS = "eagle_text_size"
    private const val KEY = "scale"

    /** The size in use now; changing it redraws every screen. */
    var scale by mutableFloatStateOf(1.0f)
        private set

    /** Pure: the size after [current] (the last one wraps to the first); an unknown value restarts at normal. */
    fun next(current: Float): Float {
        val at = LEVELS.indexOfFirst { kotlin.math.abs(it - current) < SAME }
        return if (at < 0) 1.0f else LEVELS[(at + 1) % LEVELS.size]
    }

    /** Pure: only a known size is accepted from storage. */
    fun valid(stored: Float): Float = LEVELS.firstOrNull { kotlin.math.abs(it - stored) < SAME } ?: 1.0f

    /** Pure: the size name in the owner's language. */
    fun label(lang: String, size: Float): String {
        val at = LEVELS.indexOf(valid(size))
        val names = when (lang) {
            "ar" -> listOf("صغير", "عادي", "كبير", "كبير جداً")
            "fr" -> listOf("Petit", "Normal", "Grand", "Très grand")
            else -> listOf("Small", "Normal", "Large", "Extra large")
        }
        return names[at]
    }

    /** Pure: the menu entry's title. */
    fun title(lang: String, size: Float): String =
        when (lang) { "ar" -> "حجم الخط"; "fr" -> "Taille du texte"; else -> "Text size" } + ": " + label(lang, size)

    /**
     * Dialogs and menus are windows of their own: they take the size from the window's configuration, not from the
     * screen under them. So his choice is written there too, always on top of the phone's own font size.
     */
    @Suppress("DEPRECATION") // the only way to change an open window's font size without closing his screen
    fun apply(context: Context) {
        val resources = context.resources
        val wanted = phoneScale(context) * scale
        if (context === context.applicationContext || kotlin.math.abs(resources.configuration.fontScale - wanted) < SAME) return
        val config = android.content.res.Configuration(resources.configuration).apply { fontScale = wanted }
        resources.updateConfiguration(config, resources.displayMetrics)
    }

    /** The phone's own font size, whatever Eagle chose on top of it. */
    fun phoneScale(context: Context): Float = context.applicationContext.resources.configuration.fontScale

    fun load(context: Context) {
        val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY, 1.0f)
        scale = valid(stored)
        apply(context)
    }

    fun set(context: Context, value: Float) {
        scale = valid(value)
        apply(context)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(KEY, scale).apply()
    }
}
