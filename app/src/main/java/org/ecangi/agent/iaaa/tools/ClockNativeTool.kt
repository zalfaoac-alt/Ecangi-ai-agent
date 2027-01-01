package org.ecangi.agent.iaaa.tools

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.time.Clock

class ClockNativeTool(private val clock: Clock? = null, private val locale: Locale? = null) : NativeTool {
    override val definition = ToolDefinition(
        name = "get_time",
        description = "Get the current date and time on the device.",
        parameters = JSONObject().apply { put("type", "object"); put("properties", JSONObject()) }
    )
    override suspend fun execute(arguments: JSONObject): String {
        val currentClock = clock ?: Clock.systemDefaultZone()
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", locale ?: Locale.getDefault())
            .apply { timeZone = TimeZone.getTimeZone(currentClock.zone) }
        return JSONObject().apply {
            put("status", "ok")
            put("datetime", formatter.format(Date.from(currentClock.instant())))
            put("timezone", currentClock.zone.id)
        }.toString()
    }
}
