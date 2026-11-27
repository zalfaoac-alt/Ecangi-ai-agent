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
    private const val NUM = "(?<![\\p{Nd}])\\p{Nd}{2,4}[- ]?\\p{Nd}{2,4}(?![\\p{Nd}])"
    private val CODE = Regex("(?iU)(?:\\b(?:otp|code|pin|passcode|password|verification|verify|one-time)\\b|رمز|كود|التحقق|كلمة السر|كلمة المرور|mot de passe|code de)" +
        "[^\\n]{0,40}?$NUM|$NUM[^\\n]{0,40}?(?:\\b(?:otp|code|password)\\b|رمز|كود)")
    private val MONEY = Regex("(?iU)\\b(?:debited|credited|withdrawn|transaction|balance|débité|crédité|solde)\\b|سحب|إيداع|ايداع|رصيدك|حسابك|مبلغ|تحويل")

    fun isSecretNotification(text: String): Boolean = CODE.containsMatchIn(text) || MONEY.containsMatchIn(text)
}
