package org.ecangi.agent.iaaa.screen

import android.content.Context

/**
 * Owner's choice (Dec 22 2026, replacing the Dec 10 default): the Eagle buttons (panel + Stop) are on unless he turns them off from Eagle's menu.
 * Stop and «تفعيل الخدمة» live inside Eagle (side menu and a bar above the message box).
 */
object FloatingButtons {
    private const val PREFS = "eagle_floating_buttons"
    private const val KEY = "shown"

    /** Pure: what an unset choice means. */
    fun shownBy(stored: Boolean?): Boolean = stored ?: true

    fun shown(context: Context): Boolean {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return shownBy(if (p.contains(KEY)) p.getBoolean(KEY, true) else null)
    }

    /** Main thread: saves his choice and shows or removes the buttons at once if screen control is connected. */
    fun set(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        EagleAccessibilityService.instance?.floatingButtons(on)
    }
}
