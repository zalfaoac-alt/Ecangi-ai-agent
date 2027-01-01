package org.ecangi.agent.iaaa.cite

/**
 * Splits Markdown prose into checkable statements. Citation markers after a full stop stay with their
 * sentence; a table row is one statement; fenced code is never checked.
 */
object SentenceSplitter {
    private val MARKERS_AFTER = Regex("^(?:\\s*\\[\\d{1,2}])+")
    private val LIST_NUMBER_ONLY = Regex("^\\s*\\d{1,2}$")
    private const val TERMINATORS = ".!?؟"
    private const val CLOSERS = ".!?؟\"'”’)»*_"

    fun split(text: String): List<String> {
        val out = mutableListOf<String>()
        var fence: MarkdownFence? = null
        for (line in text.replace("\r\n", "\n").split('\n')) {
            val previous = fence
            fence = MarkdownFence.advance(previous, line)
            if (previous != null || fence != null) continue
            if (line.trimStart().startsWith("|")) { add(out, line); continue }
            var start = 0
            var i = 0
            while (i < line.length) {
                val c = line[i]
                if (c in TERMINATORS && !LIST_NUMBER_ONLY.matches(line.substring(start, i))) {
                    var end = i + 1
                    while (end < line.length && line[end] in CLOSERS) end++
                    MARKERS_AFTER.find(line.substring(end))?.let { end += it.value.length }
                    if (end >= line.length || line[end].isWhitespace()) {
                        add(out, line.substring(start, end))
                        start = end
                        i = end
                        continue
                    }
                }
                i++
            }
            add(out, line.substring(start))
        }
        return out
    }

    private fun add(out: MutableList<String>, s: String) {
        val t = s.trim()
        if (t.any { it.isLetterOrDigit() }) out += t
    }
}
