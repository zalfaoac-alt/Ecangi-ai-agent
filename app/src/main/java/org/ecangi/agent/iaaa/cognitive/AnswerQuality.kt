package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser

/**
 * Part 2 §1 (answer quality): checks a finished answer against what the owner asked for in his own words
 * (TurnBrief.format) and against the house rules (no closing offer). Returns one revision instruction, or null.
 * Only the shape is checked here; facts and citations are checked by the citation verifier.
 */
object AnswerQuality {
    private val OFFER = Regex("(?i)(?:هل تريد(?:ني| مني| أن)|هل تود|هل ترغب|إذا أردت|اذا أردت|إذا بدك|اذا بدك|بدك ياني|بتحب إني|بتحب اني|إن أردت|" +
        "\\bdo you want me to\\b|\\bwould you like me to\\b|\\bwant me to\\b|\\blet me know if\\b|\\bif you(?:'d)? like\\b|\\bvoulez-vous que\\b|\\bsouhaitez-vous que\\b|\\bsi vous voulez\\b|\\bveux-tu que\\b)")
    /** A GFM separator row: |---|, |:--|, |-|, with pipes (a "- item" bullet is not one). */
    private val TABLE_ROW = Regex("^\\s*\\|?\\s*:?-+:?\\s*\\|[\\s|:-]*$")
    /** Drafts and translations end however the text ends ("Would you like me to call you?" is content). */
    private val DRAFTING = Regex("(?i)(?<!\\p{L})(?:اكتب|إكتب|اكتبلي|صغ|صيغ|حرر|حضّر|جهز|ترجم|ترجملي|رسالة|إيميل|ايميل|بريد)|\\b(?:write|draft|compose|translate|email|e-mail|message|letter|reply to)\\b|(?<!\\p{L})(?:écris|rédige|traduis|lettre|courriel)")
    private val BULLET = Regex("^\\s*(?:[-*•]|\\d+[.)])\\s+")
    private val NUMBERED = Regex("^\\s*(?:\\d+|[٠-٩]+)[.)\\-]\\s+")

    fun lines(answer: String) = answer.lines().map { it.trim() }.filter { it.isNotEmpty() && !TABLE_ROW.containsMatchIn(it) }
    fun words(answer: String) = Regex("[\\p{L}\\p{N}]+").findAll(answer.replace(Regex("\\[\\d+]"), "")).count()
    fun sentences(answer: String) = answer.replace(Regex("\\[\\d+]"), "").split(Regex("(?<=[.!?؟。])\\s+|\\n+"))
        .count { s -> s.any { it.isLetterOrDigit() } }

    /** Problems with [answer] (the text the owner will read) given his [question]. Empty = fine. */
    fun problems(question: String, answer: String, research: Boolean = false): List<String> {
        val f = TurnBrief.format(question)
        val out = mutableListOf<String>()
        val rows = answer.lines()
        if (f.table && rows.none { TABLE_ROW.containsMatchIn(it) })
            out += "He asked for a table: present the answer as a Markdown pipe table (header row, then |---| separator)."
        if (f.steps && rows.count { NUMBERED.containsMatchIn(it) } < 2)
            out += "He asked for steps: give numbered steps (1. 2. 3.)."
        if (f.list && !f.steps && !f.table && rows.count { BULLET.containsMatchIn(it) } < 2)
            out += "He asked for a list: give the points as a bullet list."
        // A research answer is not shortened here: cutting it could drop the quotes that back it.
        if (!research) {
            f.maxLines?.let { n -> lines(answer).size.let { if (it > n) out += "He asked for at most $n line(s); the answer has $it. Shorten it." } }
            f.maxSentences?.let { n -> sentences(answer).let { if (it > n) out += "He asked for at most $n sentence(s); the answer has $it. Shorten it." } }
            f.maxWords?.let { n -> words(answer).let { if (it > n + n / 5 + 2) out += "He asked for about $n words at most; the answer has $it. Shorten it." } }
        }
        val last = lines(answer).lastOrNull().orEmpty()
        if (!DRAFTING.containsMatchIn(question) && !org.ecangi.agent.iaaa.cite.TranslationRequest.isRequest(question) && OFFER.containsMatchIn(last)) out += "Remove the closing offer or question at the end (\"$last\"); end with the answer itself."
        return out
    }

    /** A revision instruction for the model's JSON reply, or null when it already follows his request. */
    fun review(question: String, raw: String): String? {
        val parsed = AnswerEnvelopeParser.parse(raw) as? AnswerEnvelopeParser.Parsed.Ok ?: return null
        val found = problems(question, parsed.envelope.answer, parsed.envelope.mode == org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode.RESEARCH).takeIf { it.isNotEmpty() } ?: return null
        return "The answer does not yet follow what the owner asked:\n" + found.joinToString("\n") { "- $it" } +
            "\nFix only that. Keep the facts, the language, the dialect, the tone and every citation marker with its quote. Answer with the same JSON envelope."
    }
}
