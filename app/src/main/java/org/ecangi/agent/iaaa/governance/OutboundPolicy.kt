package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.json.JSONArray
import org.json.JSONObject

/**
 * What may leave the phone, in one place. DeepSeek (the owner's chosen model) receives the conversation;
 * everything else gets less:
 * - Gemini backup answer: the rules, the last few turns only, never his memory, never tool results
 *   (calendar, contacts, notifications, pages), secrets masked. Switching provider never widens what is sent.
 * - Search engines: the query only, secrets (card numbers, IBAN, keys, passwords, codes) masked.
 */
object OutboundPolicy {
    const val FALLBACK_TURNS = 4
    const val HIDDEN_TOOL = "(A tool result is hidden in this backup answer.)"

    fun clean(text: String): String = SecretFilter.mask(text)

    /** Pure: the conversation as the Gemini backup may see it. */
    fun forFallback(messages: JSONArray): JSONArray {
        val all = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
        val system = all.filter { it.optString("role") == "system" && !it.optString("content").contains(DeepMemory.MARKER) }
        var turns = all.filter { it.optString("role") != "system" }.takeLast(FALLBACK_TURNS)
        turns = turns.dropWhile { it.optString("role") != "user" }.ifEmpty { all.filter { it.optString("role") == "user" }.takeLast(1) }
        return JSONArray().apply {
            (system + turns).forEach { m ->
                val role = m.optString("role")
                val content = if (role == "tool") HIDDEN_TOOL else clean(m.optString("content"))
                put(JSONObject().put("role", if (role == "tool") "user" else role).put("content", content))
            }
        }
    }

    /** Pure: a search query as it may leave the phone. */
    fun forSearch(query: String): String = clean(query)
}
