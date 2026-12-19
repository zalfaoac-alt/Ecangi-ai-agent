package org.ecangi.agent.iaaa.tools.formats

import java.text.Normalizer

/**
 * PDF text arrives in the order the glyphs sit on the page (left to right). For Arabic and Hebrew that is the visual
 * order: the last word first and each word's letters reversed. These functions put glyphs and words back in reading
 * order without splitting a glyph that stands for two letters (the lam-alef ligature), which a character-level
 * reversal turns into "al". Latin words and numbers keep their own order inside a right-to-left line.
 */
internal object BidiVisual {
    fun isRtl(text: String): Boolean = text.any {
        val d = Character.getDirectionality(it)
        d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }

    /** Presentation forms (isolated, initial, medial, final, ligatures) become the plain letters they stand for. */
    fun plain(glyph: String): String =
        if (glyph.any { it in '\uFB50'..'\uFDFF' || it in '\uFE70'..'\uFEFF' }) Normalizer.normalize(glyph, Normalizer.Form.NFKC) else glyph

    /** The glyphs of one word, left to right on the page, as the word reads. */
    fun word(glyphs: List<String>): String {
        val plain = glyphs.map(::plain)
        return if (plain.any(::isRtl)) logical(plain).joinToString("") else plain.joinToString("")
    }

    /** The words of one line, left to right on the page, as the line reads. */
    fun line(words: List<String>): String {
        val rtl = words.count(::isRtl)
        val ltr = words.size - rtl
        return when {
            rtl == 0 -> words
            rtl >= ltr -> logical(words)
            else -> rightToLeftGroupsRead(words)
        }.joinToString(" ")
    }

    /** In a left-to-right line, a group of neighbouring Arabic words still reads from its right end. */
    private fun rightToLeftGroupsRead(words: List<String>): List<String> {
        val out = ArrayList<String>(words.size)
        var i = 0
        while (i < words.size) {
            if (!isRtl(words[i])) { out += words[i++]; continue }
            var j = i
            while (j < words.size && isRtl(words[j])) j++
            out += words.subList(i, j).asReversed()
            i = j
        }
        return out
    }

    private fun logical(visual: List<String>): List<String> {
        val reversed = visual.asReversed()
        val out = ArrayList<String>(visual.size)
        var i = 0
        while (i < reversed.size) {
            if (isRtl(reversed[i])) { out += reversed[i++]; continue }
            var j = i
            while (j < reversed.size && !isRtl(reversed[j])) j++
            out += reversed.subList(i, j).asReversed()
            i = j
        }
        return out
    }
}
