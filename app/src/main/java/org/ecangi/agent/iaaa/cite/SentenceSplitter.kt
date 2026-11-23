package org.ecangi.agent.iaaa.cite

/** Splits prose into display sentences; citation markers after a full stop stay with their sentence. */
object SentenceSplitter {
    private val MARKERS_AFTER = Regex("^(?:\\s*\\[\\d{1,2}])+")
    private val LIST_NUMBER_ONLY = Regex("^\\s*\\d{1,2}$")
    private const val TERMINATORS = ".!?\u061F"
    private const val CLOSERS = ".!?\u061F\"'\u201D\u2019)\u00BB"

    fun split(text: String): List<String> {
        val out = mutableListOf<String>()
        for (line in text.replace("\r\n", "\n").split('\n')) {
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
