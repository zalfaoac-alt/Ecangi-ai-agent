package org.ecangi.agent.iaaa.cite

import java.text.Normalizer
import java.util.Locale

/**
 * SRC-14: an answer may quote a page, not republish it. This measures how much of an answer is the page's own text,
 * word
 * for word: only the order of the words counts, never what they mean, so it works in every language. It cannot see a
 * translation or a close paraphrase of a whole page, and it does not decide who owns a text.
 */
internal object CopiedText {
    /** One quotation: about two long sentences. */
    const val PASSAGE = 45
    /** All that one answer takes from one page, in passages of at least [SHORTEST] words. */
    const val PER_PAGE = 110
    /** Fewer words in a row than this are a name, a title or a common turn of phrase. */
    const val SHORTEST = 10

    data class Copy(val sourceId: String, val words: Int, val longest: Int, val opening: String)

    private val WORD = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M}]*")
    private val MARKER = Regex("\\[\\d{1,3}]")
    private val MARKS = Regex("\\p{M}+")

    private fun words(text: String): List<String> =
        WORD.findAll(Normalizer.normalize(text, Normalizer.Form.NFKC).replace(MARKER, " ")).map {
            Normalizer.normalize(it.value, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)
        }.filter { it.isNotEmpty() }.toList()

    /** The pages of which [answer] repeats more than a quotation, the most copied first. */
    fun find(answer: String, pages: Map<String, String>): List<Copy> {
        val said = words(answer)
        if (said.size < PASSAGE) return emptyList()
        return pages.mapNotNull { (id, text) -> measure(id, said, words(text)) }.sortedByDescending { it.words }
    }

    private fun measure(id: String, said: List<String>, page: List<String>): Copy? {
        if (page.size < SHORTEST) return null
        val places = HashMap<List<String>, MutableList<Int>>()
        for (i in 0..page.size - SHORTEST) {
            val at = places.getOrPut(page.subList(i, i + SHORTEST)) { ArrayList(1) }
            if (at.size < 8) at += i   // a line repeated all over a page needs no more places than this
        }
        var i = 0; var total = 0; var longest = 0; var from = 0
        while (i <= said.size - SHORTEST) {
            val run = places[said.subList(i, i + SHORTEST)]?.maxOf { same(said, i, page, it) } ?: 0
            if (run == 0) { i++; continue }
            total += run
            if (run > longest) { longest = run; from = i }
            i += run
        }
        return if (longest <= PASSAGE && total <= PER_PAGE) null else
            Copy(id, total, longest, said.subList(from, from + SHORTEST).joinToString(" "))
    }

    private fun same(a: List<String>, i: Int, b: List<String>, j: Int): Int {
        var n = 0
        while (i + n < a.size && j + n < b.size && a[i + n] == b[j + n]) n++
        return n
    }

    /**
     * What goes back to the model, once. Whether a text is free to repeat is a matter of meaning: the model judges it.
     */
    fun request(copies: List<Copy>): String? = if (copies.isEmpty()) null else buildString {
        appendLine("The answer repeats long passages of a page word for word:")
        copies.take(4).forEach { appendLine("- sourceId ${it.sourceId}: ${it.words} words, from \"${it.opening} …\"") }
        append("A page's text belongs to its author. Say it in your own words with the same facts and citations, " +
            "and keep at " +
            "most one or two short quotations, in quotation marks. Leave a passage as it is only when its text is free to " +
            "repeat (a law, an official decision, a very old work) or is the owner's own, and he asked for the text itself. " +
            "" + ChatPrompts.SAME_FORM)
    }
}
