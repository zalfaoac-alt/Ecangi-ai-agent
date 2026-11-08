package org.ecangi.agent

import android.content.Context

/** Local persisted emergency stop and network permission. Defaults are fail-safe for automation. */
class EngineControls(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ignacio_engine_controls", Context.MODE_PRIVATE)
    var internetAllowed: Boolean
        get() = prefs.getBoolean("internet_allowed", true)
        set(value) { prefs.edit().putBoolean("internet_allowed", value).commit() }
    var stopped: Boolean
        get() = prefs.getBoolean("kill_switch", false)
        set(value) { prefs.edit().putBoolean("kill_switch", value).commit() }
    fun checkActive() { check(!stopped) { "AGENT_STOPPED" } }
    fun checkNetwork() { checkActive(); check(internetAllowed) { "INTERNET_DISABLED" } }
}
