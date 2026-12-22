package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.IAAAPrompts
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.research.DeepResearchPrompts
import org.json.JSONArray
import org.json.JSONObject

/**
 * What may leave the phone, in one place. DeepSeek (the owner's chosen model) receives the conversation;
 * everything else gets less:
 * - Gemini backup answer: only his own chat, public web research and a WhatsApp analysis he approved for Gemini by
 *   name ([mayReachGemini]). It sees the task's own rules and his own last few messages: never his memory, tool results
 *   (calendar, contacts, notifications, pages) or Eagle's answers, which may repeat them; secrets are masked.
 *   Any other task (a mail summary, a memory extraction) never goes there.
 *   Notes added to the rules (situation, lessons, contradictions, apps) are private unless listed here.
 * - The owner's own backup model without his consent: Eagle's fixed chat rules and his current question. Nothing else.
 * - Search engines: the query only, secrets (card numbers, IBAN, keys, passwords, codes) masked.
 */
object OutboundPolicy {
    const val FALLBACK_TURNS = 4
    /** Openings of messages that carry his data; the code that writes them uses these same words. */
    const val MAIL_LIST_HEAD = "Gmail messages listed to the owner"
    const val LESSONS_HEAD = "Apply the owner's lessons"
    const val WHATSAPP_HEAD = "The owner approved this analysis of WhatsApp excerpts. "
    const val HIDDEN_TOOL = "(A tool result is hidden in this backup answer.)"
    const val HIDDEN_ANSWER = "(Eagle's earlier answer is hidden in this backup answer.)"

    fun clean(text: String): String = SecretFilter.mask(text)

    /** Pure: an undeclared task is private, whatever role its content is written under. */
    fun mayReachGemini(messages: JSONArray): Boolean {
        val first = messages.optJSONObject(0) ?: return false
        val heads = if (first.optString("role") == "system") listOf(ChatPrompts.OPENING, IAAAPrompts.OPENING,
            DeepResearchPrompts.SYSTEM, LESSONS_HEAD, WHATSAPP_HEAD) else listOf(DeepResearchPrompts.REPORT_HEAD)
        return heads.any { first.optString("content").trimStart().startsWith(it) }
    }

    /**
     * Pure: his chat up to his current message. What follows it (drafts, corrections that quote them) is Eagle's own
     * work on private data.
     */
    private fun upToHisMessage(all: List<JSONObject>, ownerWords: String?): List<JSONObject> {
        val words = ownerWords?.trim().orEmpty()
        val chat = all.firstOrNull()?.optString("content").orEmpty().trimStart().startsWith(ChatPrompts.OPENING)
        if (!chat || words.isEmpty()) return all
        val now = all.indexOfLast { it.optString("role") == "user" && words in it.optString("content") }
        return if (now >= 0) all.take(now + 1)
            else all.filter { it.optString("role") == "system" } + JSONObject().put("role", "user").put("content", words)
    }

    /** Pure: the conversation as the Gemini backup may see it. */
    fun forFallback(messages: JSONArray, ownerWords: String? = null): JSONArray {
        val all = upToHisMessage((0 until messages.length()).mapNotNull { messages.optJSONObject(it) }, ownerWords)
        val system = all.filter { it.optString("role") == "system" }
            .filterIndexed { i, m -> publicRules(i, m.optString("content")) }
        var turns = all.filter { it.optString("role") != "system" }.takeLast(FALLBACK_TURNS)
        turns = turns.dropWhile { it.optString("role") != "user" }.ifEmpty { all.filter { it.optString("role") == "user" }.takeLast(1) }
        return JSONArray().apply {
            (system + turns).forEach { m ->
                val role = m.optString("role")
                val content = when (role) {
                    "tool" -> HIDDEN_TOOL
                    "assistant" -> HIDDEN_ANSWER
                    else -> clean(m.optString("content"))
                }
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
