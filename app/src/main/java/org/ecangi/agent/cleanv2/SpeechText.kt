package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.ecangi.agent.iaaa.cognitive.Arabizi

/**
 * What the voice actually says, so it sounds like a person reading, not a machine spelling symbols: no markdown,
 * source numbers, links, emoji or table bars; Arabizi turned into Arabic letters; and the text cut into pieces by
 * language so Arabic is read by the Arabic voice and English or French words by theirs. Pure (tested).
 */
object SpeechText {
    data class Part(val lang: String, val text: String)

    private val MARKERS = Regex("\\[(?:S?\\d+(?:[,،]\\s*S?\\d+)*)]")
    private val URL = Regex("(?i)\\bhttps?://\\S+|\\bwww\\.\\S+")
    private val FRENCH = setOf("le", "la", "les", "des", "est", "une", "du", "et", "pour", "que", "dans", "sont", "avec", "pas", "vous", "je")
    private val ENGLISH = setOf("the", "is", "and", "of", "to", "that", "for", "with", "are", "was", "it", "you", "your")

    private fun emoji(c: Int) = Character.getType(c) == Character.OTHER_SYMBOL.toInt() || c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c == 0xFE0F

    fun clean(text: String): String {
        val plain = MarkdownLite.plain(text).replace(MARKERS, "").replace(URL, "")
        val noEmoji = buildString { plain.codePoints().forEach { if (!emoji(it)) appendCodePoint(it) } }
        return noEmoji.replace(Regex("^[|:\\-\\s]+$", RegexOption.MULTILINE), "").replace(Regex("\\s*\\|\\s*"), "، ").replace(Regex("^[•\\-*]\\s*", RegexOption.MULTILINE), "")
            .replace("—", "، ").replace(Regex("\\n{2,}"), ".\n").replace(Regex("[ \\t]{2,}"), " ").trim().take(3500)
            .let { if (Arabizi.detect(it)) Arabizi.toArabic(it) else it }
    }

    private fun latinLanguage(text: String): String {
        val words = Regex("[\\p{IsLatin}]+").findAll(text.lowercase()).map { it.value }.toList()
        return if (words.count { it in FRENCH } > words.count { it in ENGLISH }) "fr" else "en"
    }

    /** Runs of one script; digits, spaces and punctuation stay with the run they are in. */
    fun parts(text: String): List<Part> {
        val latin = latinLanguage(text)
        val out = mutableListOf<Part>(); val cur = StringBuilder(); var lang: String? = null
        for (ch in text) {
            val l = when {
                !ch.isLetter() -> null
                Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.ARABIC -> "ar"
                else -> latin
            }
            if (l != null && lang != null && l != lang) { out += Part(lang, cur.toString()); cur.clear() }
            if (l != null) lang = l
            cur.append(ch)
        }
        if (cur.isNotBlank()) out += Part(lang ?: "ar", cur.toString())
        // Neighbouring pieces of the same language are one piece (fewer pauses between voices).
        return out.filter { it.text.isNotBlank() }.fold(mutableListOf()) { acc, p ->
            if (acc.lastOrNull()?.lang == p.lang) acc[acc.size - 1] = acc.last().copy(text = acc.last().text + p.text) else acc += p
            acc
        }
    }
}
