package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.understanding.RequestUnderstanding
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
    private const val ATTACHMENT_WITHHELD =
        "No attachment was provided to this fallback. Say you could not inspect it here. Do not infer or reconstruct its contents."
    private val LEGACY_ATTACHMENT_HEADER = Regex("^(?:Document|Image file|Audio file): ", RegexOption.MULTILINE)

    private fun isFramedAttachment(text: String): Boolean =
        text.startsWith(ActionPolicy.QUESTION_PREFIX) && (ActionPolicy.OWNER_END in text || LEGACY_ATTACHMENT_HEADER.containsMatchIn(text))

    fun clean(text: String): String = SecretFilter.mask(text)

    /** Pure: the conversation as the Gemini backup may see it. */
    fun forFallback(messages: JSONArray): JSONArray {
        val all = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
        val frame = all.lastOrNull { it.optString("role") == "user" && isFramedAttachment(it.optString("content")) }
        if (frame != null) {
            // Remove the evidence itself and the surrounding system/assistant/derived user turns: a retry prompt
            // or prior answer could repeat evidence even when its original frame is outside the recent window.
            val owner = clean(ActionPolicy.userQuestion(frame.optString("content")))
            return JSONArray()
                .put(JSONObject().put("role", "system").put("content", ATTACHMENT_WITHHELD))
                .put(JSONObject().put("role", "user").put("content", owner))
        }
        val system = all.filter {
            val content = it.optString("content")
            it.optString("role") == "system" && !content.contains(DeepMemory.MARKER) &&
                !content.startsWith(RequestUnderstanding.PRIVATE_HINT_HEADER)
        }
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
