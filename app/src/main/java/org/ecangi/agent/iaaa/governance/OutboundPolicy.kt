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

    /** Conversation history and retrieved memory are private before the first native call. */
    internal fun bindPrivateContext(history: List<Pair<String, String>>, messages: JSONArray): Boolean {
        val privateHistory = history.any { it.second.isNotBlank() }
        if (privateHistory) markPrivateHistory(messages)
        return privateHistory || blocksFallback(messages)
    }

    private const val PRIVATE_HISTORY = "Eagle internal: conversation history is private."
    private fun markPrivateHistory(messages: JSONArray) {
        messages.put(JSONObject().put("role", "system").put("content", PRIVATE_HISTORY))
    }

    /** Do not retry a private context at a different provider merely because the first failed. */
    internal fun blocksFallback(messages: JSONArray): Boolean = (0 until messages.length()).any { i ->
        val message = messages.optJSONObject(i) ?: return@any false
        val text = message.optString("content")
        when (message.optString("role")) {
            "system" -> text == PRIVATE_HISTORY || DeepMemory.MARKER in text
            "user" -> text.startsWith("User question: ") && '\n' in text
            // A later turn may already echo the tool result; removing just the raw row is not enough.
            "tool" -> true
            else -> false
        }
    }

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

    private val SEARCH_SECRETS = listOf(
        Regex("(?<![0-9٠-٩])(?:[0-9٠-٩][ -]?){13,19}(?![0-9٠-٩])"),       // card / account numbers
        Regex("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b"),                 // IBAN
        Regex("\\b(?:sk|pk|gsk|tvly|AIza)[-_A-Za-z0-9]{16,}"),        // API keys
        Regex("(?i)(?:password|passcode|pin|otp|cvv|mot de passe|كلمة (?:ال)?(?:سر|مرور)|رمز التحقق)\\s*[:=]\\s*\\S+"))

    /** Pure: a search query as it may leave the phone ("" = nothing left worth searching: do not send it). */
    fun forSearch(query: String): String {
        val masked = SEARCH_SECRETS.fold(query) { t, p -> p.replace(t, "") }.replace(Regex("\\s{2,}"), " ").trim()
        return if (masked.count { it.isLetter() } < 2) "" else masked
    }
}
