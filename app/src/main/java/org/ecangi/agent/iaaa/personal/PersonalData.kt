package org.ecangi.agent.iaaa.personal

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Pure parts of the personal-data tools: day ranges, event and contact rows, and what is never shown. */
object PersonalData {
    const val MAX_DAYS = 31
    const val MAX_ROWS = 60

    /** [from, from + days) in epoch milliseconds, days clamped to 1..31. */
    fun range(from: LocalDate, days: Int, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val d = days.coerceIn(1, MAX_DAYS)
        val start = from.atStartOfDay(zone).toInstant().toEpochMilli()
        return start to from.plusDays(d.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun localTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDateTime().toString().take(16)

    fun events(rows: List<Triple<String, Long, Long>>, locations: List<String>, zone: ZoneId = ZoneId.systemDefault()): JSONArray =
        JSONArray().apply {
            rows.take(MAX_ROWS).forEachIndexed { i, (title, start, end) ->
                put(JSONObject().put("title", title).put("start", localTime(start, zone)).put("end", localTime(end, zone))
                    .put("location", locations.getOrNull(i).orEmpty()))
            }
        }

    /** One-time codes and money-app alerts never leave the phone, even if Android shows them. */
    private val CODE = Regex("(?i)(?:\\b(?:otp|code|pin|passcode|verification|verify)\\b|رمز|كود|التحقق|code de)[^\\n]{0,40}?\\b\\d{4,8}\\b|\\b\\d{4,8}\\b[^\\n]{0,40}?(?:\\b(?:otp|code)\\b|رمز|كود)")

    fun isSecretNotification(text: String): Boolean = CODE.containsMatchIn(text)
}
