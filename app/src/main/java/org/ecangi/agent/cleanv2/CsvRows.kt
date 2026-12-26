package org.ecangi.agent.cleanv2

/** The cells of a CSV or TSV file. The separator is the one its first lines really use. */
internal object CsvRows {
    private const val LOOKED_AT = 10

    fun of(text: String, limit: Int): List<List<String>> {
        val separator = separator(text)
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var at = 0
        fun endCell() { row += cell.toString().trim(); cell.setLength(0) }
        fun endRow() {
            endCell()
            if (row.any { it.isNotEmpty() }) rows += row
            row = ArrayList()
        }
        while (at < text.length && rows.size < limit) {
            val c = text[at++]
            when {
                quoted && c == '"' && text.getOrNull(at) == '"' -> { cell.append('"'); at++ }
                c == '"' && (quoted || cell.isBlank()) -> quoted = !quoted
                quoted -> cell.append(c)
                c == separator -> endCell()
                c == '\n' -> endRow()
                c != '\r' -> cell.append(c)
            }
        }
        if (rows.size < limit && (cell.isNotEmpty() || row.isNotEmpty())) endRow()
        return rows
    }

    internal fun separator(text: String): Char {
        val lines = text.lineSequence().filter { it.isNotBlank() }.take(LOOKED_AT).toList()
        return listOf(',', ';', '\t', '|').maxBy { mark ->
            val counts = lines.map { line -> line.count { it == mark } }
            // The same number on every line is what a separator looks like; a comma inside a sentence is not.
            (counts.minOrNull() ?: 0) * LOOKED_AT + (if (counts.distinct().size == 1) counts.sum() else 0)
        }
    }
}
