package org.ecangi.agent.iaaa.cite

/**
 * Models sometimes decorate a citation marker ("[7 في هذه الفقرة]", "[source 3]", "[2, 5]"). The verifier and
 * the screen only understand the plain form "[n]", so a decorated marker leaked into the answer as raw text.
 * Each form is rewritten to plain markers before the answer is checked; nothing else in the text changes.
 */
object CitationMarkers {
    private val TRAILING = Regex("\\[\\s*(\\d{1,3})\\s*[-–—,،:]?\\s*(?:في هذه الفقرة|في الفقرة|هنا|in this paragraph|" +
        "in this sentence|here|dans ce paragraphe|ici)\\s*]", RegexOption.IGNORE_CASE)
    private val LEADING = Regex("\\[\\s*(?:المصدر|مصدر|المرجع|مرجع|source|src|ref\\.?|réf\\.?)\\s*(\\d{1,3})\\s*]",
        RegexOption.IGNORE_CASE)
    private val LIST = Regex("\\[\\s*(\\d{1,3}(?:\\s*[,،;]\\s*\\d{1,3})+)\\s*]")

    private val SEPARATOR = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")
    private val AFTER_ROW = Regex("^(\\s*\\|.*\\S)\\s*\\|\\s*((?:\\[\\d{1,3}]\\s*)+)\\|?\\s*$")

    /**
     * A number written after the last bar of a table row made one more column and pulled the table apart. It belongs
     * in the
     * row's last cell. A row that has just as many cells as the table is left alone: its last cell may be the sources.
     */
    private fun insideRows(text: String): String {
        if ('|' !in text) return text
        val lines = text.split("\n").toMutableList()
        var fenced = false; var columns = 0
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("```")) fenced = !fenced
            if (fenced || !line.startsWith("|")) { columns = 0; continue }
            if (columns == 0) columns = lines.getOrNull(i + 1)?.takeIf(SEPARATOR::matches)?.let(::cells) ?: continue
            if (cells(line) > columns) AFTER_ROW.find(lines[i])?.let {
                lines[i] = it.groupValues[1] + " " + it.groupValues[2].trim() + " |" }
        }
        return lines.joinToString("\n")
    }

    private fun cells(row: String) = row.trim().removePrefix("|").removeSuffix("|").replace("\\|", "").count {
        it == '|' } + 1

    fun normalize(text: String, declared: Set<Int>? = null): String = LiteralSpans.prose(insideRows(text)) { part ->
        var out = TRAILING.replace(part) { "[${it.groupValues[1]}]" }
        out = LEADING.replace(out) { "[${it.groupValues[1]}]" }
        LIST.replace(out) { m ->
            val values = m.groupValues[1].split(Regex("\\s*[,،;]\\s*"))
            val previous = out.substring(0, m.range.first).trimEnd().lastOrNull()
            if (previous == null || previous in "=([{:" || declared != null &&
                values.any { it.toIntOrNull() !in declared })
                m.value
            else values.joinToString("") { "[$it]" }
        }
    }
}
