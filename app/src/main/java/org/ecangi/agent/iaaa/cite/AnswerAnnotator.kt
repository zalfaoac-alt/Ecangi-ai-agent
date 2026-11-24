package org.ecangi.agent.iaaa.cite

/** Places a status flag right after every UNVERIFIED or DERIVED statement, ready for MarkdownLite. */
object AnswerAnnotator {
    fun annotate(result: CitedAnswerVerifier.Result): String {
        val text = result.answer.replace("\r\n", "\n")
        if (text.isBlank()) return text
        val inserts = mutableListOf<Triple<Int, Char, Boolean>>()
        var cursor = 0
        var missed = false
        for (seg in result.segments) {
            val flag = when (seg.status) {
                CitedAnswerVerifier.Status.UNVERIFIED -> MarkdownLite.FLAG_UNVERIFIED
                CitedAnswerVerifier.Status.DERIVED -> MarkdownLite.FLAG_DERIVED
                else -> null
            }
            val at = text.indexOf(seg.text, cursor)
            if (at < 0) { if (flag == MarkdownLite.FLAG_UNVERIFIED) missed = true; continue }
            cursor = at + seg.text.length
            if (flag == null) continue
            // In a table row the flag goes in the first cell (the row's name), so it is seen without scrolling.
            val row = seg.text.startsWith("|") && seg.text.endsWith("|") && seg.text.length > 1
            inserts += if (row) Triple(at + seg.text.indexOf('|', 1), flag, true) else Triple(cursor, flag, false)
        }
        val out = StringBuilder(text)
        inserts.sortedByDescending { it.first }.forEach { (pos, flag, row) -> out.insert(pos, if (row) "$flag " else " $flag") }
        // Fail safe: a warning that cannot be placed is never dropped.
        if (missed) out.append("\n\n").append(MarkdownLite.FLAG_UNVERIFIED)
        return out.toString()
    }
}
