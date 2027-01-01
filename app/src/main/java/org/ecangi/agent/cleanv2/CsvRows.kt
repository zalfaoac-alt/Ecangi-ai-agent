package org.ecangi.agent.cleanv2

/** The cells of a CSV or TSV file. The separator is the one its first lines really use. */
internal object CsvRows {
    private const val LOOKED_AT = 10
    private val MARKS = listOf(',', ';', '\t', '|')

    fun of(text: String, limit: Int, truncated: Boolean = false): List<List<String>> {
        val separator = separator(text)
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var wasQuoted = false // what stood between quotes is his data, spaces too
        var at = 0
        fun endCell() {
            row += if (wasQuoted) cell.toString() else cell.toString().trim()
            cell.setLength(0)
            wasQuoted = false
        }
        fun endRow() {
            val blankLine = row.isEmpty() && !wasQuoted && cell.isBlank()
            endCell()
            if (!blankLine) rows += row
            row = ArrayList()
        }
        while (at < text.length && rows.size < limit) {
            val c = text[at++]
            when {
                quoted && c == '"' && text.getOrNull(at) == '"' -> { cell.append('"'); at++ }
                quoted && c == '"' -> quoted = false
                quoted -> cell.append(c)
                c == '"' && !wasQuoted && cell.isBlank() -> { quoted = true; wasQuoted = true; cell.setLength(0) }
                c == separator -> endCell()
                c == '\n' || c == '\r' -> {
                    if (c == '\r' && text.getOrNull(at) == '\n') at++
                    endRow()
                }
                wasQuoted && !c.isWhitespace() -> throw IllegalArgumentException("Unexpected text after quoted CSV field")
                !wasQuoted -> cell.append(c)
            }
        }
        if (rows.size < limit) {
            require(!quoted || truncated) { "Incomplete quoted CSV field" }
            if (!truncated && !quoted) endRow()
        }
        return rows
    }

    internal fun separator(text: String): Char {
        val lines = marksPerRow(text)
        return MARKS.maxBy { mark ->
            val counts = lines.map { it[MARKS.indexOf(mark)] }
            // The same number on every line is what a separator looks like; a comma inside a sentence is not.
            (counts.minOrNull() ?: 0) * LOOKED_AT + (if (counts.distinct().size == 1) counts.sum() else 0)
        }
    }

    /** How often each mark stands outside quotes in the first rows; a line break between quotes does not end a row. */
    private fun marksPerRow(text: String): List<IntArray> {
        val rows = ArrayList<IntArray>()
        var counts = IntArray(MARKS.size)
        var quoted = false
        var cellIsBlank = true
        var rowIsBlank = true
        for (c in text) {
            if (rows.size == LOOKED_AT) break
            when {
                c == '"' && (quoted || cellIsBlank) -> { quoted = !quoted; cellIsBlank = true; rowIsBlank = false }
                quoted -> Unit
                c == '\n' || c == '\r' -> {
                    if (!rowIsBlank) rows += counts
                    counts = IntArray(MARKS.size); cellIsBlank = true; rowIsBlank = true
                }
                c in MARKS -> { counts[MARKS.indexOf(c)]++; cellIsBlank = true; rowIsBlank = false }
                !c.isWhitespace() -> { cellIsBlank = false; rowIsBlank = false }
            }
        }
        if (!rowIsBlank && rows.size < LOOKED_AT) rows += counts
        return rows
    }
}
