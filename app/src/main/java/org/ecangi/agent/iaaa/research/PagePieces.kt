package org.ecangi.agent.iaaa.research

/** Whole pages for the reader: nothing is cut away, a long page is read in pieces that end where a paragraph ends. */
internal object PagePieces {
    /** What one reading takes in: a technical size, not a limit on what is read. */
    private const val PIECE = 24_000
    private const val AROUND = 350

    /** Groups of pages and of pieces of pages, each small enough for one reading. */
    fun of(pages: List<DeepResearchEngine.Page>, size: Int = PIECE): List<List<DeepResearchEngine.Page>> {
        val groups = mutableListOf<MutableList<DeepResearchEngine.Page>>()
        var room = 0
        pages.flatMap { page -> cut(page.text, size).map { page.copy(text = it) } }.forEach { piece ->
            if (groups.isEmpty() || piece.text.length > room) { groups += mutableListOf<DeepResearchEngine.Page>()
                room = size }
            groups.last() += piece
            room -= piece.text.length
        }
        return groups
    }

    private fun cut(text: String, size: Int): List<String> {
        val out = mutableListOf<String>()
        var from = 0
        while (text.length - from > size) {
            val end = sequenceOf("\n\n", "\n", ". ", " ").map { text.lastIndexOf(it, from + size - 1) }
                .firstOrNull { it > from + size / 2 }?.plus(1) ?: (from + size)
            out += text.substring(from, end)
            from = end
        }
        return out + text.substring(from)
    }

    /** The lines of the page around a quote: they tell the writer what the quote is about. */
    fun around(text: String, quote: String): String {
        val at = text.indexOf(quote)
        if (at < 0) return ""
        val from = text.indexOf(' ', maxOf(0, at - AROUND)).takeIf { at > AROUND && it in 0 until at } ?:
            maxOf(0, at - AROUND)
        val to = minOf(text.length, at + quote.length + AROUND)
        val end = if (to == text.length) to else text.lastIndexOf(' ', to).coerceAtLeast(at + quote.length)
        return text.substring(from, end).replace(Regex("\\s+"), " ").trim()
    }
}
