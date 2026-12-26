package org.ecangi.agent.cleanv2.components

import org.json.JSONObject

/** Pure: a plain sentence in the owner's language for tools whose raw input is JSON. Null means "show it as it is". */
internal object ApprovalPhrases {
    private val PHONE = setOf("dial", "compose_message", "set_alarm", "set_timer", "add_calendar_event")

    fun sentence(tool: String, argumentsJson: String, arabic: Boolean): String? {
        val a = if (tool in PHONE) runCatching { JSONObject(argumentsJson) }.getOrNull() else null
        return a?.let { describe(tool, it, arabic) }
    }

    private fun describe(tool: String, a: JSONObject, arabic: Boolean): String? = when (tool) {
        "dial" -> dial(a, arabic)
        "compose_message" -> message(a, arabic)
        "set_alarm" -> alarm(a, arabic)
        "set_timer" -> timer(a, arabic)
        else -> event(a, arabic)
    }

    private fun field(a: JSONObject, key: String) = a.optString(key).trim()

    private fun dial(a: JSONObject, arabic: Boolean): String? = field(a, "number").takeIf { it.isNotEmpty() }
        ?.let { if (arabic) "الرقم: $it" else "Number: $it" }

    private fun alarm(a: JSONObject, arabic: Boolean): String? = field(a, "time").takeIf { it.isNotEmpty() }
        ?.let { (if (arabic) "الساعة $it" else "At $it") + label(field(a, "label"), arabic) }

    private fun timer(a: JSONObject, arabic: Boolean): String? = a.optInt("seconds", 0).takeIf { it > 0 }
        ?.let {
            (if (arabic) "المدة: " else "Length: ") + ApprovalUnits.duration(it, arabic) +
                label(field(a, "label"), arabic)
        }

    private fun event(a: JSONObject, arabic: Boolean): String? {
        val title = field(a, "title").takeIf { it.isNotEmpty() } ?: return null
        val place = field(a, "location")
        return buildString {
            val start = field(a, "start").let { ApprovalWords.moment(it) ?: it }
            append(if (arabic) "العنوان: $title\nالبدء: $start" else "Title: $title\nStarts: $start")
            if (place.isNotEmpty()) append(if (arabic) "\nالمكان: $place" else "\nPlace: $place")
        }
    }

    private fun label(text: String, arabic: Boolean) =
        if (text.isEmpty()) "" else if (arabic) "\nالعنوان: $text" else "\nLabel: $text"

    private fun message(a: JSONObject, arabic: Boolean): String? {
        val body = field(a, "text")
        val to = field(a, "to")
        val subject = field(a, "subject")
        return body.takeIf { it.isNotEmpty() }?.let {
            buildString {
                val way = ApprovalUnits.channel(field(a, "channel").lowercase(), arabic)
                append(if (arabic) "عبر: " else "Through: ").append(way)
                if (to.isNotEmpty()) append(if (arabic) "\nإلى: $to" else "\nTo: $to")
                if (subject.isNotEmpty()) append(if (arabic) "\nالموضوع: $subject" else "\nSubject: $subject")
                append(if (arabic) "\nالنص:\n$it" else "\nText:\n$it")
            }
        }
    }
}

/** Pure: the small words a phone approval needs, in the owner's language. */
internal object ApprovalUnits {
    private const val SECONDS_PER_MINUTE = 60

    fun channel(name: String, arabic: Boolean) = when (name) {
        "whatsapp" -> "WhatsApp"
        "sms" -> if (arabic) "رسالة نصية" else "SMS"
        "email" -> if (arabic) "البريد" else "e-mail"
        else -> name
    }

    fun duration(seconds: Int, arabic: Boolean): String {
        val m = seconds / SECONDS_PER_MINUTE
        val s = seconds % SECONDS_PER_MINUTE
        val parts = buildList {
            if (m > 0) add(if (arabic) "$m دقيقة" else "$m min")
            if (s > 0) add(if (arabic) "$s ثانية" else "$s sec")
        }
        return parts.joinToString(if (arabic) " و" else " ")
    }
}
