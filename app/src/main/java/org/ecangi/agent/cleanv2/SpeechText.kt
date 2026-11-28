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
            .replace("—", "، ").replace(Regex("\\n{2,}"), ".\n").replace(Regex("[ \\t]{2,}"), " ").trim()   // never cut: the whole answer is read (TtsManager plays it in pieces)
            .let { if (Arabizi.detect(it)) Arabizi.toArabic(it) else it }
    }

    /**
     * The answer in pieces of at most [max] characters, cut at sentence ends (then commas, then spaces), in order,
     * nothing dropped — what a TTS engine accepts in one go.
     */
    fun chunks(text: String, max: Int = 1_000): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder()
        fun flush() { if (cur.isNotBlank()) out += cur.toString().trim(); cur.clear() }
        for (sentence in text.split(Regex("(?<=[.!?؟。\\n])\\s*"))) {
            var s = sentence
            while (s.length > max) {   // one very long sentence: cut at the last comma or space before the limit
                val cut = maxOf(s.lastIndexOf('،', max), s.lastIndexOf(',', max), s.lastIndexOf(' ', max)).takeIf { it > max / 3 } ?: max
                flush(); out += s.substring(0, cut).trim(); s = s.substring(cut).trimStart(' ', '،', ',')
            }
            if (cur.length + s.length + 1 > max) flush()
            if (s.isNotBlank()) { if (cur.isNotEmpty()) cur.append(' '); cur.append(s.trim()) }
        }
        flush(); return out
    }

    private fun latinLanguage(text: String): String {
        val words = Regex("[\\p{IsLatin}]+").findAll(text.lowercase()).map { it.value }.toList()
        return if (words.count { it in FRENCH } > words.count { it in ENGLISH }) "fr" else "en"
    }

    /** Runs of one script; digits, spaces and punctuation stay with the run they are in. */
    fun parts(text: String, latinHint: String? = null): List<Part> {
        val latin = latinHint ?: latinLanguage(text)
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
        if (cur.isNotBlank()) out += Part(lang ?: latinHint ?: "ar", cur.toString())
        // Neighbouring pieces of the same language are one piece (fewer pauses between voices).
        return out.filter { it.text.isNotBlank() }.fold(mutableListOf()) { acc, p ->
            if (acc.lastOrNull()?.lang == p.lang) acc[acc.size - 1] = acc.last().copy(text = acc.last().text + p.text) else acc += p
            acc
        }
    }
}
