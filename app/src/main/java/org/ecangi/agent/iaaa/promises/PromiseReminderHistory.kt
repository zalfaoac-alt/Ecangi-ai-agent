package org.ecangi.agent.iaaa.promises

import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import org.json.JSONObject

/** A persisted manual dispatch attempt: empty id means the alarm outcome was not verified. */
internal object PromiseReminderHistory {
    const val FIELD = "reminderHistory"
    private const val MAX_ENTRIES = 100
    private const val MAX_ISO_YEAR = 9999
    private val scheduleId = Regex("[a-fA-F0-9]{8}")

    fun validId(id: String): Boolean = scheduleId.matches(id)

    fun valid(history: Map<String, String>): Boolean = history.size <= MAX_ENTRIES && history.all { (minute, id) ->
        val at = try { LocalDateTime.parse(minute) } catch (_: DateTimeParseException) { null }
        at != null && at.year in 1..MAX_ISO_YEAR && at.second == 0 && at.nano == 0 && at.toString() == minute &&
            (id.isEmpty() || validId(id))
    }

    fun read(row: JSONObject): Map<String, String> {
        if (!row.has(FIELD)) return emptyMap()
        val values = row.getJSONObject(FIELD)
        require(values.length() <= MAX_ENTRIES) { "Too many promise reminder records" }
        return values.keys().asSequence().associateWith { values.get(it) as? String ?: error("Invalid reminder id") }
    }
}
