package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.TextDocuments.xml

/**
 * Changes words inside the XML of a Word, PowerPoint or Excel file and nothing around them: the fonts, colours,
 * logos, margins and every other byte of his template stay as they were. Office cuts one sentence into several
 * pieces, so the words are looked for in the whole paragraph and written back into its pieces.
 */
internal object OfficeWords {
    private val TOKEN = Regex("<((?:\\w+:)?t)(\\s[^>]*)?>([^<]*)</(?:\\w+:)?t>|" +
        "</?(?:\\w+:)?(?:p|si|is|br|tab)(?=[\\s>/])")
    private val ENTITY = Regex("&(#x[0-9A-Fa-f]{1,6}|#[0-9]{1,7}|lt|gt|amp|quot|apos);")
    private const val HEX = 16

    private class Piece(val range: IntRange, val tag: String, val attributes: String, var text: String) {
        var changed = false
        fun written(): String {
            val keep = if ("xml:space" in attributes) "" else " xml:space=\"preserve\""
            val space = if (tag.startsWith("a:")) "" else keep   // PowerPoint has no such attribute
            return "<$tag$attributes$space>${xml(text)}</$tag>"
        }
    }

    /** The paragraphs of one part, as he reads them. */
    fun paragraphs(part: String): List<String> = groups(part).map { group -> group.joinToString("") { it.text } }

    fun count(part: String, find: String): Int = paragraphs(part).sumOf { DocumentEdit.occurrences(it, find) }

    fun replace(part: String, find: String, with: String): String {
        val groups = groups(part)
        groups.forEach { replaceIn(it, find, with) }
        val out = StringBuilder(part)
        groups.flatten().filter { it.changed }.asReversed().forEach {
            out.replace(it.range.first, it.range.last + 1, it.written())
        }
        return out.toString()
    }

    private fun groups(part: String): List<List<Piece>> {
        val groups = mutableListOf(mutableListOf<Piece>())
        TOKEN.findAll(part).forEach { token ->
            if (token.groupValues[1].isEmpty()) {
                if (groups.last().isNotEmpty()) groups.add(mutableListOf())
            } else groups.last() += Piece(token.range, token.groupValues[1], token.groupValues[2],
                plain(token.groupValues[3]))
        }
        return groups.filter { it.isNotEmpty() }
    }

    /** From the last place to the first, so the places still to be changed do not move. */
    private fun replaceIn(pieces: List<Piece>, find: String, with: String) {
        val whole = pieces.joinToString("") { it.text }
        val places = ArrayList<Int>()
        var at = whole.indexOf(find)
        while (at >= 0) { places += at; at = whole.indexOf(find, at + find.length) }
        places.asReversed().forEach { start -> write(pieces, start, start + find.length, with) }
    }

    private fun write(pieces: List<Piece>, start: Int, end: Int, with: String) {
        var from = 0
        var written = false
        pieces.forEach { piece ->
            val to = from + piece.text.length
            if (from < end && to > start) {
                val head = piece.text.take((start - from).coerceAtLeast(0))
                val tail = piece.text.drop((end - from).coerceAtMost(piece.text.length))
                piece.text = head + (if (written) "" else with) + tail
                piece.changed = true
                written = true
            }
            from = to
        }
    }

    internal fun plain(text: String): String = ENTITY.replace(text) { match ->
        when (val name = match.groupValues[1]) {
            "lt" -> "<"
            "gt" -> ">"
            "amp" -> "&"
            "quot" -> "\""
            "apos" -> "'"
            else -> {
                val code = if (name[1] == 'x') name.drop(2).toInt(HEX) else name.drop(1).toInt()
                if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
            }
        }
    }
}
