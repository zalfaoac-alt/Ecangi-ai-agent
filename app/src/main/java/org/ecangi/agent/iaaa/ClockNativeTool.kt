package org.ecangi.agent.iaaa

import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Read-only device clock; timezone is included to avoid ambiguous dates. */
class ClockNativeTool : NativeTool {
    override val definition = ToolDefinition("current_datetime",
        "Get the device's current local date, time, UTC offset and timezone.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 0)
        val now = ZonedDateTime.now()
        return JSONObject().put("date", now.toLocalDate().toString())
            .put("datetime", now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .put("timezone", now.zone.id).toString()
    }
}
