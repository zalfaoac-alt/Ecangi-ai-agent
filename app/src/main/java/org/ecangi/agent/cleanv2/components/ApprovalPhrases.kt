package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.words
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
        ?.let { words(arabic, "الرقم: %s", it) }

    private fun alarm(a: JSONObject, arabic: Boolean): String? = field(a, "time").takeIf { it.isNotEmpty() }
        ?.let { (words(arabic, "الساعة %s", it)) + label(field(a, "label"), arabic) }

    private fun timer(a: JSONObject, arabic: Boolean): String? = a.optInt("seconds", 0).takeIf { it > 0 }
        ?.let {
            (words(arabic, "المدة: ")) + ApprovalUnits.duration(it, arabic) +
                label(field(a, "label"), arabic)
        }

    private fun event(a: JSONObject, arabic: Boolean): String? {
        val title = field(a, "title").takeIf { it.isNotEmpty() } ?: return null
        val place = field(a, "location")
        return buildString {
            val start = field(a, "start").let { ApprovalWords.moment(it) ?: it }
            append(words(arabic, "العنوان: %s\nالبدء: %s", title, start))
            if (place.isNotEmpty()) append(words(arabic, "\nالمكان: %s", place))
        }
    }

    private fun label(text: String, arabic: Boolean) =
        if (text.isEmpty()) "" else words(arabic, "\nالعنوان: %s", text)

    private fun message(a: JSONObject, arabic: Boolean): String? {
        val body = field(a, "text")
        val to = field(a, "to")
        val subject = field(a, "subject")
        return body.takeIf { it.isNotEmpty() }?.let {
            buildString {
                val way = ApprovalUnits.channel(field(a, "channel").lowercase(), arabic)
                append(words(arabic, "عبر: ")).append(way)
                if (to.isNotEmpty()) append(words(arabic, "\nإلى: %s", to))
                if (subject.isNotEmpty()) append(words(arabic, "\nالموضوع: %s", subject))
                append(words(arabic, "\nالنص:\n%s", it))
            }
        }
    }
}

/** Pure: the small words a phone approval needs, in the owner's language. */
internal object ApprovalUnits {
    private const val SECONDS_PER_MINUTE = 60

    fun channel(name: String, arabic: Boolean) = when (name) {
        "whatsapp" -> "WhatsApp"
        "sms" -> words(arabic, "رسالة نصية")
        "email" -> words(arabic, "البريد")
        else -> name
    }

    fun duration(seconds: Int, arabic: Boolean): String {
        val m = seconds / SECONDS_PER_MINUTE
        val s = seconds % SECONDS_PER_MINUTE
        val parts = buildList {
            if (m > 0) add(words(arabic, "%s دقيقة", m))
            if (s > 0) add(words(arabic, "%s ثانية", s))
        }
        return parts.joinToString(if (arabic) " و" else " ")
    }
}
