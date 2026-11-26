package org.ecangi.agent.iaaa

object AnswerLanguage {
    private val french = "le la les des est une du et pour que dans sont au".split(" ").toSet()
    private val english = "the is and of to that for with are was it".split(" ").toSet()
    private fun latinLanguage(answer: String): String? {
        val words = Regex("[\\p{IsLatin}]+").findAll(answer.lowercase(java.util.Locale.ROOT)).map { it.value }.toList()
        if (words.size < 8) return null
        val fr = words.count { it in french }
        val en = words.count { it in english }
        return when {
            fr > en -> "fr"
            en > fr -> "en"
            else -> null
        }
    }

    fun correction(question: String, answer: String): String? {
        val lang = ToolLimitEnding.languageOf(question)
        val letters = answer.filter { it.isLetter() }
        if (letters.isEmpty()) return null
        val arabic = letters.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
        val wrong = if (lang == "ar") arabic * 100L < letters.length * 50L
            else arabic * 100L > letters.length * 30L
        if (!wrong && (lang == "ar" || latinLanguage(answer)?.let { it != lang } != true)) return null
        val language = when (lang) {
            "ar" -> "Arabic"
            "fr" -> "French"
            else -> "English"
        }
        return "Rewrite the whole answer in $language. Keep citation numbers and quotes unchanged."
    }
}
