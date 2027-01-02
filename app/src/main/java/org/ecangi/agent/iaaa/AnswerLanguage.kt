package org.ecangi.agent.iaaa

object AnswerLanguage {
    private val french = "le la les des est une du et pour que dans sont au".split(" ").toSet()
    private val english = "the is and of to that for with are was it".split(" ").toSet()
    private fun latinLanguage(answer: String): String? {
        val words = Regex("[\\p{sc=Latin}]+").findAll(answer.lowercase(java.util.Locale.ROOT)).map { it.value }.toList()
        if (words.size < 8) return null
        val fr = words.count { it in french }
        val en = words.count { it in english }
        return when {
            fr > en -> "fr"
            en > fr -> "en"
            else -> null
        }
    }

    /** "…in English", "بالإنجليزية", "en français": the owner named the language of the answer. */
    private const val LANG_AR = "(إنجليزية|انجليزية|إنجليزي|انجليزي|إنكليزية|انكليزية|انكليزي|فرنسية|فرنسي|عربية|عربي)"
    private val EXPLICIT = Regex("(?i)\\b(?:write|answer|reply|respond|say|draft|explain|put|summari[sz]e|give|tell)\\b[^.?!؟]{0,80}?\\b(?:in|into)\\s+(english|french|arabic)\\b|" +
        "\\b(?:écris|réponds|rédige|explique|résume|donne|dis)[^.?!]{0,80}?\\ben\\s+(anglais|français|francais|arabe)\\b|" +
        "(?<!\\p{L})(?:اكتب|اكتبي|جاوب|جاوبني|أجب|اجب|رد|ردّ|صغ|اشرح|لخص|لخّص|عطيني|اعطني|أعطني|قلي|قلّي|قول)(?:ها|ه|ي|لي|ني|يلي|لنا)?(?!\\p{L})" +
        "[^.؟?!]{0,80}?(?:بال|إلى ال|الى ال|الي ال)$LANG_AR")

    /** The language the answer must be in: the one the owner asked for, else the language he wrote in. */
    fun required(question: String): String {
        val translated = if (org.ecangi.agent.iaaa.cite.TranslationRequest.isRequest(question))
            org.ecangi.agent.iaaa.cite.TranslationRequest.target(question) else null
        return translated ?: EXPLICIT.find(question)?.let { m ->
            val name = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().lowercase(java.util.Locale.ROOT)
            when {
                name.startsWith("eng") || name.startsWith("ang") || "نجليز" in name || "نكليز" in name -> "en"
                name.startsWith("fr") || "فرنس" in name -> "fr"
                else -> "ar"
            }
        } ?: ToolLimitEnding.languageOf(question)
    }

    fun correction(question: String, answer: String): String? {
        // Arabizi ("kifak, shu 3am ta3mel?"): the answer stays in Latin letters, Lebanese words — never forced to
        // English.
        if (org.ecangi.agent.iaaa.cognitive.Arabizi.detect(question) && EXPLICIT.find(question) == null &&
            !org.ecangi.agent.iaaa.cite.TranslationRequest.isRequest(question)) {
            val l = answer.filter { it.isLetter() }
            val ar = l.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
            return if (l.isNotEmpty() && ar * 100L > l.length * 30L)
                "Rewrite the whole answer in Arabizi (Lebanese Arabic in Latin letters and numbers, as the owner wrote). Keep citation numbers and quotes unchanged."
            else null
        }
        return check(required(question), answer)
    }

    /**
     * Owner's rule (Dec 12 2026): no word list decides which language he wants. The model states it in the envelope
     * ("language"); only an answer whose letters contradict the model's own choice is sent back. Nothing stated: no
     * check.
     */
    fun correctionFor(declared: String?, answer: String, question: String): String? {
        val d = declared?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        return when {
            d == "arabizi" -> {
                val l = answer.filter { it.isLetter() }
                val ar = l.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
                if (l.isNotEmpty() && ar * 100L > l.length * 30L)
                    "Rewrite the whole answer in Arabizi (Lebanese Arabic in Latin letters and numbers, as the owner wrote). Keep citation numbers and quotes unchanged."
                else null
            }
            d == "en" || d.startsWith("english") -> check("en", answer)
            d == "fr" || d.startsWith("french") -> check("fr", answer)
            d.startsWith("ar") -> check("ar", answer)
            d.isNotEmpty() -> null   // any other language he wanted: the mind's own choice stands
            // Not stated: the script he wrote in (letters, not a word list).
            else -> check(ToolLimitEnding.languageOf(question), answer)
        }
    }

    private fun check(lang: String, answer: String): String? {
        val letters = answer.filter { it.isLetter() }
        if (letters.isEmpty()) return null
        val arabic = letters.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
        val wrong = if (lang == "ar") arabic * 100L < letters.length * 50L
            else arabic * 100L > letters.length * 30L
        return if (!wrong && (lang == "ar" || latinLanguage(answer)?.let { it != lang } != true)) null else {
            val language = when (lang) {
                "ar" -> "Arabic"
                "fr" -> "French"
                else -> "English"
            }
            "Rewrite the whole answer in $language. Keep citation numbers and quotes unchanged."
        }
    }
}
