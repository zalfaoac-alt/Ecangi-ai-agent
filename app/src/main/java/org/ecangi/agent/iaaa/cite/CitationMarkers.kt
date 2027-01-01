package org.ecangi.agent.iaaa.cite

/**
 * Models sometimes decorate a citation marker ("[7 في هذه الفقرة]", "[source 3]", "[2, 5]"). The verifier and
 * the screen only understand the plain form "[n]", so a decorated marker leaked into the answer as raw text.
 * Each form is rewritten to plain markers before the answer is checked; nothing else in the text changes.
 */
object CitationMarkers {
    private val TRAILING = Regex("\\[\\s*(\\d{1,3})\\s*[-–—,،:]?\\s*(?:في هذه الفقرة|في الفقرة|هنا|in this paragraph|" +
        "in this sentence|here|dans ce paragraphe|ici)\\s*]", RegexOption.IGNORE_CASE)
    private val LEADING = Regex("\\[\\s*(?:المصدر|مصدر|المرجع|مرجع|source|src|ref\\.?|réf\\.?)\\s*(\\d{1,3})\\s*]", RegexOption.IGNORE_CASE)
    private val LIST = Regex("\\[\\s*(\\d{1,3}(?:\\s*[,،;]\\s*\\d{1,3})+)\\s*]")

    fun normalize(text: String, declared: Set<Int>? = null): String = LiteralSpans.prose(text) { part ->
        var out = TRAILING.replace(part) { "[${it.groupValues[1]}]" }
        out = LEADING.replace(out) { "[${it.groupValues[1]}]" }
        LIST.replace(out) { m ->
            val values = m.groupValues[1].split(Regex("\\s*[,،;]\\s*"))
            val previous = out.substring(0, m.range.first).trimEnd().lastOrNull()
            if (previous == null || previous in "=([{:" || declared != null && values.any { it.toIntOrNull() !in declared })
                m.value
            else values.joinToString("") { "[$it]" }
        }
    }
}
