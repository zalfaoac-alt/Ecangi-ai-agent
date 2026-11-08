package org.ecangi.agent

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import org.json.JSONObject

/** Starts user-visible Android activities; never silently sends external messages. */
class SystemTool(private val context: Context, override val name: String) : LocalAgentTool {
    override val description = "User-visible Android intent: open_app {package:string}, set_alarm {hour:int,minute:int}"
    override suspend fun run(input: String): String {
        EngineControls(context).checkActive()
        val args = JSONObject(input)
        val intent = when (name) {
            "open_app" -> {
                val pkg = args.getString("package")
                require(pkg.matches(Regex("[a-zA-Z][a-zA-Z0-9_.]{2,199}")))
                context.packageManager.getLaunchIntentForPackage(pkg)
                    ?: error("App not installed or launchable")
            }
            "set_alarm" -> {
                val hour = args.getInt("hour")
                val minute = args.getInt("minute")
                require(hour in 0..23 && minute in 0..59)
                Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            }
            else -> error("Unknown system action")
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Opened user-visible activity; completion is not verified"
    }
}
