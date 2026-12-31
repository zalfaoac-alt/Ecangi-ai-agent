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

    private fun day(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()

    fun events(rows: List<Triple<String, Long, Long>>, locations: List<String>, zone: ZoneId = ZoneId.systemDefault(),
               allDay: Set<Int> = emptySet()): JSONArray =
        JSONArray().apply {
            rows.take(MAX_ROWS).forEachIndexed { i, (title, start, end) ->
                val event = JSONObject().put("title", title)
                // The calendar keeps a day-long event from midnight to midnight in UTC: it has days, and no hour.
                if (i in allDay) event.put("all_day", true).put("start", day(start)).put("end", day(end - 1))
                else event.put("start", localTime(start, zone)).put("end", localTime(end, zone))
                put(event
                    .put("location", locations.getOrNull(i).orEmpty()))
            }
        }

    /** One-time codes and money-app alerts never leave the phone, even if Android shows them. */
    private const val NUM = "(?<![\\p{Nd}])\\p{Nd}{2,4}[- ]?\\p{Nd}{2,4}(?![\\p{Nd}])"
    private val CODE = Regex("(?i)(?:\\b(?:otp|code|pin|passcode|password|verification|verify|one-time)\\b|رمز|كود|التحقق|كلمة السر|كلمة المرور|mot de passe|code de)" +
        "[^\\n]{0,40}?$NUM|$NUM[^\\n]{0,40}?(?:\\b(?:otp|code|password)\\b|رمز|كود)")
    private val MONEY = Regex("(?i)\\b(?:debited|credited|withdrawn|transaction|balance|débité|crédité|solde)\\b|سحب|إيداع|ايداع|رصيدك|حسابك|مبلغ|تحويل")

    fun isSecretNotification(text: String): Boolean = CODE.containsMatchIn(text) || MONEY.containsMatchIn(text)
}
