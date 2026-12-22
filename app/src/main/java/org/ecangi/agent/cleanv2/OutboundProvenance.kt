package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tells the owner, on the approval card, which words of a text about to leave the phone did NOT come from his own
 * messages. It compares words only: it is not a privacy check and says so. No list of "private words" is involved.
 */
internal object OutboundProvenance {
    private val CARRIES_TEXT = setOf("council_ask", "mcp_act", "mcp_read", "mcp_discover", "tool_find")
    private const val MAX_SHOWN = 20

    /** Pure: the text a call sends outward, as the model wrote it. */
    fun outgoing(tool: String, arguments: JSONObject): String? = when (tool) {
        "council_ask" -> arguments.optString("question")
        "mcp_discover" -> arguments.optString("query")
        "tool_find" -> org.ecangi.agent.iaaa.orchestra.ToolRequest.outgoing(arguments)
        "mcp_act", "mcp_read" -> strings(arguments.optJSONObject("arguments"))
        else -> null
    }

    fun applies(tool: String) = tool in CARRIES_TEXT

    /** Pure: the card line. [owner] is null when the owner's own messages are not known to this call. */
    fun note(text: String, owner: PhoneIntents.Owner?): String {
        if (owner == null) return "Where these words came from is unknown here / " +
            "مصدر هذه الكلمات غير معروف هنا"
        val own = ActionPolicy.distinctWords(owner.text + " " + owner.earlier)
        val foreign = ActionPolicy.distinctWords(text).filter { it !in own }.sorted()
        val head = "Written by Eagle's model, not by you. This compares words only; it is not a privacy check. / " +
            "كتبه نموذج إيغل لا أنت. مقارنة كلمات فقط وليست فحص خصوصية."
        return if (foreign.isEmpty()) "$head\nEvery longer word is in your own messages. / " +
            "كل الكلمات الطويلة من رسائلك."
        else "$head\nWords not from your messages (${foreign.size}): ${foreign.take(MAX_SHOWN).joinToString(", ")}" +
            (if (foreign.size > MAX_SHOWN) ", …" else "") + " / كلمات ليست من رسائلك"
    }

    private fun strings(value: Any?): String = when (value) {
        is JSONObject -> value.keys().asSequence().joinToString(" ") { strings(value.opt(it)) }
        is JSONArray -> (0 until value.length()).joinToString(" ") { strings(value.opt(it)) }
        is String -> value
        null -> ""
        else -> value.toString()
    }
}
