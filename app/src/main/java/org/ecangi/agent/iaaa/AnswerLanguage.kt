package org.ecangi.agent.iaaa

object AnswerLanguage {
    fun correction(question: String, answer: String): String? {
        val lang = ToolLimitEnding.languageOf(question)
        val letters = answer.filter { it.isLetter() }
        if (letters.isEmpty()) return null
        val arabic = letters.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
        val wrong = if (lang == "ar") arabic * 100L < letters.length * 50L
            else arabic * 100L > letters.length * 30L
        if (!wrong) return null
        val language = when (lang) {
            "ar" -> "Arabic"
            "fr" -> "French"
            else -> "English"
        }
        return "Rewrite the whole answer in $language. Keep citation numbers and quotes unchanged."
    }
}
