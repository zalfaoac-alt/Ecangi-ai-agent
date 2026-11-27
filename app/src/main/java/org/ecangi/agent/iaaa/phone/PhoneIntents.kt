package org.ecangi.agent.iaaa.phone

import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Pure parts of the phone actions: times, dates, Lebanese phone numbers and WhatsApp links.
 * Every phone action only opens the right app with the details filled in; the owner presses the final button.
 */
object PhoneIntents {
    /** "7:30", "07:30", "19.05" → (hour, minute); null when it is not a time of day. */
    fun timeOfDay(text: String): Pair<Int, Int>? {
        val m = Regex("^\\s*(\\d{1,2})[:.](\\d{2})\\s*$").find(text) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) h to min else null
    }

    /** "2026-12-03T09:30" (local time) → epoch milliseconds. */
    fun epochMillis(local: String, zone: ZoneId = ZoneId.systemDefault()): Long? =
        runCatching { LocalDateTime.parse(local.trim()).atZone(zone).toInstant().toEpochMilli() }.getOrNull()

    /** International digits for WhatsApp: "+961 3 123 456", "00961…", or a Lebanese local "03 123456" → "9613123456". */
    fun internationalDigits(number: String): String? {
        var d = number.filter { it.isDigit() || it == '+' }
        if (d.startsWith("+")) d = d.drop(1) else if (d.startsWith("00")) d = d.drop(2)
        else if (d.startsWith("0") && d.length in 7..9) d = "961" + d.drop(1)
        d = d.filter { it.isDigit() }
        return d.takeIf { it.length in 8..15 }
    }

    fun whatsappUrl(number: String?, text: String): String {
        val body = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        val to = number?.let(::internationalDigits)
        return if (to != null) "https://wa.me/$to?text=$body" else "https://wa.me/?text=$body"
    }

    /** The owner's own words for this request; set by ChatTurn before the model runs. */
    @Volatile var ownerRequest: String = ""

    private val ASKED = mapOf(
        "set_alarm" to Regex("(?i)منب|نب[ّ]?هني|فيقني|فيّقني|صحيني|صحّيني|\\balarm|wake me|réveil"),
        "set_timer" to Regex("(?i)مؤقت|تايمر|عد تنازلي|\\btimer|minuteur"),
        "add_calendar_event" to Regex("(?i)موعد|مواعيد|تقويم|ذك[ّ]?رني|اجتماع|calendar|appointment|meeting|remind|rendez-vous|rappelle|agenda"),
        "compose_message" to Regex("(?i)رسال|واتس|sms|ايميل|إيميل|بريد|ابعت|ابعث|أرسل|ارسل|email|e-mail|message|whatsapp|courriel|envoie|send|text"),
        "dial" to Regex("(?i)اتصل|اتّصل|دق[ّ]? ع|دق[ّ]? ل|رن[ّ]? ع|\\bcall\\b|appelle|phone"),
        "navigate" to Regex("(?i)خذني|خدني|وصلني|وصّلني|طريق|خريطة|كيف بروح|كيف أصل|كيف اصل|navigate|directions|route|maps|itinéraire|emmène")
    )

    /** A phone action runs only when the owner's own message asked for that kind of action (not a web page). */
    fun ownerAsked(tool: String, request: String = ownerRequest): Boolean = ASKED[tool]?.containsMatchIn(request) == true
}
