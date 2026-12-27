package org.ecangi.agent.iaaa.cite

/** Presentation normalization only touches prose. Fences, inline code, links and quoted evidence are byte-preserved. */
internal object LiteralSpans {
    private val token = Regex("(?m)^[ \\t]*(`{3,}|~{3,})[^\\r\\n]*|^[ \\t]*>[^\\r\\n]*|`+|(?i:(?:https?|ftp)://|mailto:)\\S+|\\S+@\\S+")

    fun prose(text: String, change: (String) -> String): String = buildString(text.length) {
        var at = 0
        while (at < text.length) {
            val next = token.find(text, at)
            if (next == null) { append(change(text.substring(at))); break }
            val start = next.range.first
            append(change(text.substring(at, start)))
            val fence = next.groups[1]?.value
            val end = when {
                fence != null -> {
                    val pattern = Regex("(?m)^[ \\t]*" + Regex.escape(fence.first().toString()) +
                        "{${fence.length},}[ \\t]*\\r?$")
                    pattern.find(text, next.range.last + 1)?.range?.last?.plus(1) ?: text.length
                }
                next.value.all { it == '`' } -> inlineEnd(text, next.range.last + 1, next.value)
                else -> next.range.last + 1
            }
            append(text.substring(start, end))
            at = end
        }
    }

    private fun inlineEnd(text: String, from: Int, delimiter: String): Int {
        var i = text.indexOf(delimiter, from)
        while (i >= 0) {
            val end = i + delimiter.length
            if (text.getOrNull(i - 1) != '`' && text.getOrNull(end) != '`') return end
            i = text.indexOf(delimiter, end)
        }
        // Incomplete inline code is not known to be prose; preserve its line.
        return text.indexOf('\n', from).takeIf { it >= 0 } ?: text.length
    }
}
