package org.ecangi.agent.iaaa.cite

/** Places a status flag right after every UNVERIFIED or DERIVED statement, ready for MarkdownLite. */
object AnswerAnnotator {
    /**
     * C5 (AUD-05): the answer as plain text, with a written label after each research sentence that is not established,
     * so a copy, the history and read-aloud never present it as fact. Unchanged when every sentence is backed.
     */
    fun labelled(result: CitedAnswerVerifier.Result, question: String = ""): String {
        val plain = result.plainText
        if (result.mode != CitedAnswerVerifier.Mode.RESEARCH) return plain
        val failing = result.segments.filter { it.status == CitedAnswerVerifier.Status.UNVERIFIED }
        if (failing.isEmpty()) return plain
        val label = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question.ifBlank { plain })) {
            "ar" -> "(غير موثّق)"; "fr" -> "(non vérifié)"; else -> "(not verified)"
        }
        var out = plain
        var cursor = 0
        for (seg in failing) {
            val text = CitedAnswerVerifier.stripMarkers(seg.text).trimEnd()
            val at = out.indexOf(text, cursor)
            if (at < 0) continue
            val end = at + text.length
            out = out.substring(0, end) + " " + label + out.substring(end)
            cursor = end + label.length + 1
        }
        return out
    }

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
