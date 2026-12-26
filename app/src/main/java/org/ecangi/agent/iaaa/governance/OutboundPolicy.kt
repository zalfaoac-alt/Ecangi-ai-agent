package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.IAAAPrompts
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.research.DeepResearchPrompts
import org.json.JSONArray
import org.json.JSONObject

/**
 * What may leave the phone, in one place. DeepSeek (the owner's chosen model) receives the conversation;
 * everything else gets less:
 * - Gemini backup answer: only his own chat, public web research and a WhatsApp analysis he approved for Gemini by
 *   name ([mayReachGemini]). In his chat it sees Eagle's fixed rules and his current question, nothing else: no
 *   attachment, memory, tool result or earlier message; secrets are masked.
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
    const val QUESTION_ONLY = "You see only the owner's current question. If it depends on earlier messages, an " +
        "attachment, his mail or his notes, say in one sentence that they are not available in this backup answer."
    const val HIDDEN_ANSWER = "(Eagle's earlier answer is hidden in this backup answer.)"

    fun clean(text: String): String = Pseudonyms.without(SecretFilter.mask(text), "•••")

    /** Pure: an undeclared task is private, whatever role its content is written under. */
    fun mayReachGemini(messages: JSONArray): Boolean {
        val first = messages.optJSONObject(0) ?: return false
        val heads = if (first.optString("role") == "system") listOf(ChatPrompts.OPENING, IAAAPrompts.OPENING,
            DeepResearchPrompts.SYSTEM, LESSONS_HEAD, WHATSAPP_HEAD) else listOf(DeepResearchPrompts.REPORT_HEAD)
        return heads.any { first.optString("content").trimStart().startsWith(it) }
    }

    /**
     * Pure: what Gemini may see, or null when nothing may go. In his chat that is his current question exactly as he
     * wrote it, taken from the request itself ([ownerWords]) and never searched for among the messages: attachments,
     * mail, answers and Eagle's corrections are written there too, some of them under his role.
     */
    fun forGemini(messages: JSONArray, ownerWords: String?): JSONArray? = when {
        !mayReachGemini(messages) -> null
        isChat(messages) -> questionOnly(messages, ownerWords)
        else -> forFallback(messages)
    }

    private fun isChat(messages: JSONArray): Boolean = messages.optJSONObject(0)
        ?.takeIf { it.optString("role") == "system" }
        ?.optString("content").orEmpty().trimStart().startsWith(ChatPrompts.OPENING)

    /** Pure: a task that is not his chat (public research, an approved WhatsApp analysis), without private parts. */
    fun forFallback(messages: JSONArray): JSONArray {
        val all = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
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
        val words = ownerWords?.let(::clean)?.trim().orEmpty()
        return if (words.isEmpty() || !isChat(messages)) null
            else JSONArray().put(JSONObject().put("role", "system")
                .put("content", messages.getJSONObject(0).getString("content") + "\n\n" + QUESTION_ONLY))
                .put(JSONObject().put("role", "user").put("content", words))
    }

    private val SEARCH_SECRETS = listOf(
        Regex("(?<![0-9٠-٩])(?:[0-9٠-٩][ -]?){13,19}(?![0-9٠-٩])"),       // card / account numbers
        Regex("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b"),                 // IBAN
        Regex("\\b(?:sk|pk|gsk|tvly|AIza)[-_A-Za-z0-9]{16,}"),        // API keys
        Regex("(?i)(?:password|passcode|pin|otp|cvv|mot de passe|كلمة (?:ال)?(?:سر|مرور)|رمز التحقق)\\s*[:=]\\s*\\S+"))

    /** Pure: a search query as it may leave the phone ("" = nothing left worth searching: do not send it). */
    fun forSearch(query: String): String {
        val shaped = SEARCH_SECRETS.fold(BackupSecretValues.withoutCredentials(query)) { t, p -> p.replace(t, "") }
        val known = PrivateValues.find(shaped).filter { it.kind !in Pseudonyms.REACHABLE }
            .foldRight(shaped) { found, text -> text.removeRange(found.range) }
        val masked = Pseudonyms.without(known, "").replace(Regex("\\s{2,}"), " ").trim()
        return if (masked.count { it.isLetter() } < 2) "" else masked
    }
}
