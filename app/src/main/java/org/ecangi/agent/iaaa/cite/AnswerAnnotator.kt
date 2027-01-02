package org.ecangi.agent.iaaa.cite

/** Places a status flag right after every UNVERIFIED, DERIVED or INFERRED statement, ready for MarkdownLite. */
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
        // D1 (Batch 3): segments are placed in answer order, every segment advancing the cursor (not only the failing
        // ones), so a repeated sentence is labelled where its own occurrence is; an unplaceable one is never dropped.
        val inserts = ArrayList<Pair<Int, String>>()
        var cursor = 0
        var missed = false
        for (seg in result.segments) {
            val text = CitedAnswerVerifier.stripMarkers(seg.text).trimEnd()
            if (text.isEmpty()) continue
            val at = plain.indexOf(text, cursor)
            if (at < 0) { if (seg.status == CitedAnswerVerifier.Status.UNVERIFIED) missed = true; continue }
            cursor = at + text.length
            if (seg.status == CitedAnswerVerifier.Status.UNVERIFIED) inserts += cursor to " $label"
        }
        val out = StringBuilder(plain)
        inserts.sortedByDescending { it.first }.forEach { (pos, lab) -> out.insert(pos, lab) }
        if (missed) out.append("\n\n").append(label)
        return out.toString()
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
                CitedAnswerVerifier.Status.INFERRED -> MarkdownLite.FLAG_INFERRED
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
        inserts.sortedByDescending { it.first }.forEach { (pos, flag, row) -> out.insert(pos, if (row) "$flag " else
            " $flag") }
        // Fail safe: a warning that cannot be placed is never dropped.
        if (missed) out.append("\n\n").append(MarkdownLite.FLAG_UNVERIFIED)
        return out.toString()
    }
}
