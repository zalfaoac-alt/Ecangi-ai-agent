package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.json.JSONArray
import org.json.JSONObject

/**
 * What may leave the phone, in one place. DeepSeek (the owner's chosen model) receives the conversation;
 * everything else gets less:
 * - Gemini backup answer: the task's own rules, the last few turns only, never his memory, never tool results
 *   (calendar, contacts, notifications, pages), secrets masked. Switching provider never widens what is sent.
 *   Notes added to the rules (situation, lessons, contradictions, apps) are private unless listed here.
 * - The owner's own backup model without his consent: Eagle's fixed chat rules and his current question. Nothing else.
 * - Search engines: the query only, secrets (card numbers, IBAN, keys, passwords, codes) masked.
 */
object OutboundPolicy {
    const val FALLBACK_TURNS = 4
    /** Openings of messages that carry his data; the code that writes them uses these same words. */
    const val MAIL_LIST_HEAD = "Gmail messages listed to the owner"
    const val LESSONS_HEAD = "Apply the owner's lessons"
    const val HIDDEN_TOOL = "(A tool result is hidden in this backup answer.)"

    fun clean(text: String): String = SecretFilter.mask(text)

    /** Pure: the conversation as the Gemini backup may see it. */
    fun forFallback(messages: JSONArray): JSONArray {
        val all = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
        val system = all.filter { it.optString("role") == "system" }
            .filterIndexed { i, m -> publicRules(i, m.optString("content")) }
        var turns = all.filter { it.optString("role") != "system" }.takeLast(FALLBACK_TURNS)
        turns = turns.dropWhile { it.optString("role") != "user" }.ifEmpty { all.filter { it.optString("role") == "user" }.takeLast(1) }
        return JSONArray().apply {
            (system + turns).forEach { m ->
                val role = m.optString("role")
                val private = role == "tool" || m.optString("content").startsWith(MAIL_LIST_HEAD)
                val content = if (private) HIDDEN_TOOL else clean(m.optString("content"))
                put(JSONObject().put("role", if (role == "tool") "user" else role).put("content", content))
            }
        }
    }

    /** Pure: an unknown system message is private. Only the task's first rules and two fixed notes may leave. */
    private fun publicRules(position: Int, content: String): Boolean = when {
        content.contains(DeepMemory.MARKER) || content.startsWith(LESSONS_HEAD) -> false
        position == 0 -> true
        else -> content.startsWith("Current device time: ") || content == EvidenceScope.SUPPLIED_INSTRUCTION
    }

    /**
     * Pure: what a model without his consent may see, or null when this is not his own chat question: a side task
     * (a mail summary, a memory extraction) carries private content, so it never goes there at all.
     */
    fun questionOnly(messages: JSONArray, ownerWords: String?): JSONArray? {
        val rules = messages.optJSONObject(0)?.takeIf { it.optString("role") == "system" }
            ?.optString("content").orEmpty()
        val words = ownerWords?.let(::clean)?.trim().orEmpty()
        return if (words.isEmpty() || !rules.trimStart().startsWith(ChatPrompts.OPENING)) null
            else JSONArray().put(JSONObject().put("role", "system").put("content", rules))
                .put(JSONObject().put("role", "user").put("content", words))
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
