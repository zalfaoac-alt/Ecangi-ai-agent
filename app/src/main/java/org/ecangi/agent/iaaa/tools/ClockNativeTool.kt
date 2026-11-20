package org.ecangi.agent.iaaa.tools

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ClockNativeTool : NativeTool {
    override val definition = ToolDefinition(
        name = "get_time",
        description = "Get the current date and time on the device.",
        parameters = JSONObject().apply { put("type", "object"); put("properties", JSONObject()) }
    )
    override suspend fun execute(arguments: JSONObject): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault())
        return JSONObject().apply {
            put("status", "ok")
            put("datetime", formatter.format(Date()))
            put("timezone", java.util.TimeZone.getDefault().id)
        }.toString()
    }
}
