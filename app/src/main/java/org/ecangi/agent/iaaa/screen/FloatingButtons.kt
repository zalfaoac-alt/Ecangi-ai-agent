package org.ecangi.agent.iaaa.screen

import android.content.Context

/**
 * Owner's choice (Dec 10 2026): no floating buttons over the phone unless he turns them on from Eagle's menu.
 * Stop and «تفعيل الخدمة» live inside Eagle (side menu and a bar above the message box).
 */
object FloatingButtons {
    private const val PREFS = "eagle_floating_buttons"
    private const val KEY = "shown"

    /** Pure: what an unset choice means. */
    fun shownBy(stored: Boolean?): Boolean = stored ?: false

    fun shown(context: Context): Boolean {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return shownBy(if (p.contains(KEY)) p.getBoolean(KEY, false) else null)
    }

    /** Main thread: saves his choice and shows or removes the buttons at once if screen control is connected. */
    fun set(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        EagleAccessibilityService.instance?.floatingButtons(on)
    }
}
