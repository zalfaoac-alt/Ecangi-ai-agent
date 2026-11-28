package org.ecangi.agent.iaaa.cite

/**
 * "ترجم السيرة الذاتية إلى الإنجليزية": the answer is the owner's own text in another language, not a claim
 * about the world. Quote-checking and the revision round do not apply; the revision had turned an English
 * translation back into the document's Arabic.
 */
object TranslationRequest {
    /** An order to translate: it opens the message, or it names where to ("… into English", "… إلى الفرنسية"). */
    private val ORDER = Regex("(?i)^\\s*(?:من فضلك\\s+|please\\s+|can you\\s+|peux-tu\\s+)?(?:ترجم|ترجمي|ترجملي|ترجم لي|translate|traduis|traduire)")
    private const val LANGS = "(?:إنجليزي|انجليزي|إنكليزي|انكليزي|فرنسي|عربي|english|french|arabic|anglais|français|francais|arabe)"
    private val INTO = Regex("(?i)(?:ترجم|ترجمة|translate|tradui|traduction).{0,120}?" +
        "(?:(?:\\binto|\\bto|\\ben)\\s+|(?:إلى|الى|الي)\\s+(?:ال)?|(?<!\\p{L})لل)$LANGS")

    private val QUESTION = Regex("(?i)^\\s*(?:ما|ماذا|ما هي|ما هو|هل|كيف|متى|ليش|لماذا|what|which|who|when|why|is|are|quel|quelle|qui|est-ce)(?!\\p{L})")
    /** Quoted words plus a target distinguish a request to render a phrase from a question about language. */
    private val HOW_TO_SAY = Regex(
        """(?iu)^\s*(?:how (?:do|would|can) (?:i|you|we) say|comment (?:dit[- ]on|dire)|كيف [أا]قول|شو بيقولوا|kif (?:b2oul|men2oul|b[a]?2ul))(?!\p{L}).{1,140}?["«‘“']"""
    )

    /** "ما هي أفضل ترجمة … إلى الإنجليزية؟" asks about a translation; it does not order one. */
    fun isRequest(question: String): Boolean {
        if (ORDER.containsMatchIn(question) || HOW_TO_SAY.containsMatchIn(question) && target(question) != null) return true
        val q = question.trim()
        if (q.endsWith("?") || q.endsWith("؟") || QUESTION.containsMatchIn(q)) return false
        return INTO.containsMatchIn(q)
    }

    private val TO_EN = Regex("(?i)(?:الإنجليزية|الانجليزية|الإنجليزيه|الانجليزيه|الإنكليزية|الانكليزية|English|anglais)")
    private val TO_FR = Regex("(?i)(?:الفرنسية|الفرنسيه|الفرنساوي|French|français|francais|farans[ei])")
    private val TO_AR = Regex("(?i)(?:العربية|العربيه|Arabic|arabe)")

    /** The language asked for ("into English" → "en"); null when the owner named none or several. */
    fun target(question: String): String? {
        val hits = listOfNotNull("en".takeIf { TO_EN.containsMatchIn(question) }, "fr".takeIf { TO_FR.containsMatchIn(question) },
            "ar".takeIf { TO_AR.containsMatchIn(question) })
        return hits.singleOrNull()
    }

    fun arabicShare(text: String): Double {
        val arabic = text.count { it in '\u0600'..'\u06FF' }
        val latin = text.count { it in 'A'..'Z' || it in 'a'..'z' || it in 'À'..'ÿ' }
        return if (arabic + latin == 0) 0.0 else arabic.toDouble() / (arabic + latin)
    }

    /**
     * A translation that came back in the wrong script (the model copied the original) gets one more round
     * with a plain instruction. null = the translation looks right, or the target is unknown.
     */
    fun review(question: String, raw: String): String? {
        val target = target(question) ?: return null
        val answer = (AnswerEnvelopeParser.parse(raw) as? AnswerEnvelopeParser.Parsed.Ok)?.envelope?.answer ?: raw
        // The prompt asks for a one-line introduction in the owner's language: judge only what follows it.
        val body = answer.trim().substringAfter('\n', answer).ifBlank { answer }
        val share = arabicShare(body)
        val wrong = if (target == "ar") share < 0.5 else share > 0.3
        if (!wrong) return null
        val name = mapOf("en" to "English", "fr" to "French", "ar" to "Arabic")[target]
        return "Your answer repeats the original text instead of translating it. Translate the whole text into $name now: " +
            "one short introduction in the owner's language, then the complete translation entirely in $name. Answer with the same JSON envelope."
    }
}
