package org.ecangi.agent.iaaa.cite

/**
 * SRC-R01: a quote is evidence only together with the sentence it was cut from. "approved" cut out of "approved only
 * after a review" says something the page does not. This finds, in the page itself, the whole sentences a quote
 * touches;
 * nothing is added that the page does not say there, and nothing is judged by the words it contains.
 */
internal object SourceSentence {
    private const val ENDS = ".!?؟。！？"
    private const val CLOSERS = ".!?؟。！？\"'”’)»*_"
    /** A page without sentence ends (a menu, a long table line) is shown up to this far on each side of the quote. */
    private const val REACH = 400
    /** The least length of a line that was folded because the page was full, not because the words ended. */
    private const val LINE = 40

    /** The page's own text around [at] until [end] (exclusive), widened to whole sentences. */
    data class Context(val text: String, val complete: Boolean)

    fun around(page: String, at: Int, end: Int): Context {
        val from = leftEdge(page, at)
        val to = rightEdge(page, end)
        val complete = (from == 0 || startsHere(page, from)) && (to == page.length || endsHere(page, to))
        return Context(page.substring(from, to).trim(), complete)
    }

    private fun leftEdge(page: String, at: Int): Int {
        var from = at
        while (from > 0 && at - from < REACH && !startsHere(page, from)) from--
        while (from in 1..<at && !startsHere(page, from) && !page[from - 1].isWhitespace()) from++
        return from
    }

    private fun rightEdge(page: String, end: Int): Int {
        var to = end
        while (to < page.length && to - end < REACH && !endsHere(page, to)) to++
        while (to in end + 1..<page.length && !endsHere(page, to) && !page[to].isWhitespace()) to--
        return to
    }

    /** Does a sentence of [page] end just before [i]? */
    private fun endsHere(page: String, i: Int): Boolean {
        if (page[i] == '\n' || page[i] == '\r') return !goesOn(page, i, newLine = true)
        var last = i - 1
        while (last >= 0 && page[last] in CLOSERS && page[last] !in ENDS) last--
        val ended = last >= 0 && page[last] in ENDS
        val apart = ended && page[i] !in CLOSERS && (page[i].isWhitespace() || page[last] in "。！？")
        return apart && !goesOn(page, i, newLine = false)
    }

    private fun startsHere(page: String, i: Int): Boolean {
        if (page[i].isWhitespace()) return false
        var gap = i
        while (gap > 0 && page[gap - 1].isWhitespace()) gap--
        return when (gap) {
            0 -> true
            i -> page[i - 1] in "。！？"
            // The break is where the text before it stops, or at a new line between the two.
            else -> (gap..<i).any { endsHere(page, it) }
        }
    }

    /**
     * The text after a break belongs to the sentence before it when it begins with a small letter ("the U.S. only
     * after…",
     * a line folded in the middle of a sentence). An empty line always ends it.
     */
    private fun goesOn(page: String, i: Int, newLine: Boolean): Boolean {
        var next = i
        var lines = 0
        while (next < page.length && page[next].isWhitespace()) {
            if (page[next] == '\n') lines++
            next++
        }
        return next < page.length && lines <= 1 &&
            if (newLine) overTheLine(page, i, next) else page[next].isLowerCase()
    }

    /** Is the line that ends at [i] still open, and does the text at [next] go on with it? */
    private fun overTheLine(page: String, i: Int, next: Int): Boolean {
        var last = i - 1
        while (last >= 0 && page[last].isWhitespace()) last--
        val open = last >= 0 && (page[last].isLetterOrDigit() || page[last] in ",،;؛-")
        val start = page.lastIndexOf('\n', last) + 1
        val hasWords = page.substring(start, last + 1).trim().any(Char::isWhitespace)
        return open && (hasWords || folded(page[next], last - start + 1) || page[next].isLowerCase())
    }

    /** Arabic has no small letters: there a full-width line that stops without a stop goes on in the next one. */
    private fun folded(next: Char, length: Int) = length >= LINE && next.isLetter() && !next.isUpperCase() && !next.isLowerCase()

    /** The parts of [quote] that are sentences, by the same rule: a part that begins with a small letter goes on. */
    fun split(quote: String): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        for (i in 1..<quote.length) {
            if (endsHere(quote, i)) {
                quote.substring(start, i).trim().takeIf { it.any(Char::isLetterOrDigit) }?.let(out::add)
                start = i
            }
        }
        quote.substring(start).trim().takeIf { it.any(Char::isLetterOrDigit) }?.let(out::add)
        return out
    }
}
