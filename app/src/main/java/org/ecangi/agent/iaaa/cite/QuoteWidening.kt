package org.ecangi.agent.iaaa.cite

/**
 * W2: a quote shorter than the 20-character minimum (typically a table cell such as "2025 5,849,420")
 * is widened to the neighbouring lines of the same page, so the evidence shown is still verbatim and
 * long enough to be meaningful. Whitespace and line breaks between the quote's words may differ.
 */
object QuoteWidening {
    private const val MIN = 20
    private const val MAX = 300

    private fun length(s: String) = s.trim().replace(Regex("\\s+"), " ").length

    /** Start of the [count]-th non-blank line before the line that starts at [lineStart]. */
    private fun back(page: String, lineStart: Int, count: Int): Int {
        var start = lineStart
        var left = count
        while (left > 0 && start > 0) {
            var prev = page.lastIndexOf('\n', start - 2) + 1
            while (prev > 0 && page.substring(prev, start).isBlank()) prev = page.lastIndexOf('\n', prev - 2) + 1
            if (page.substring(prev, start).isBlank()) break
            start = prev
            left--
        }
        return start
    }

    /** End of the [count]-th non-blank line after the line that ends at [lineEnd]. */
    private fun forward(page: String, lineEnd: Int, count: Int): Int {
        var end = lineEnd
        var left = count
        while (left > 0 && end < page.length) {
            var next = page.indexOf('\n', end + 1).let { if (it < 0) page.length else it }
            while (next < page.length && page.substring(end, next).isBlank())
                next = page.indexOf('\n', next + 1).let { if (it < 0) page.length else it }
            if (page.substring(end, next).isBlank()) break
            end = next
            left--
        }
        return end
    }

    fun widen(page: String, quote: String, accept: (String) -> Boolean): String? {
        val words = quote.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val pattern = Regex(words.joinToString("\\s+") { Regex.escape(it) })
        for (match in pattern.findAll(page).take(5)) {
            val lineStart = page.lastIndexOf('\n', match.range.first - 1) + 1
            val lineEnd = page.indexOf('\n', match.range.last + 1).let { if (it < 0) page.length else it }
            for (total in 0..6) for (b in total downTo 0) {
                val f = total - b
                if (b > 4 || f > 2) continue
                val text = page.substring(back(page, lineStart, b), forward(page, lineEnd, f)).trim()
                val size = length(text)
                if (size > MAX) break
                if (size >= MIN && accept(text)) return text
            }
        }
        return null
    }
}
