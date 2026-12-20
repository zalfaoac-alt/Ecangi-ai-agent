package org.ecangi.agent.iaaa

/**
 * Eagle's own receipts (what a council member or an MCP server said) are shown to the owner but are never fed back
 * to a model, a summary, a suggestion or a backup answer: they are wrapped in invisible marks, and [strip] removes
 * every marked span at the boundaries where text leaves for a model. An unclosed mark removes everything after it.
 */
object ReceiptMarks {
    const val START = "\u2060\u2064\u2060"
    const val END = "\u2064\u2060\u2064"

    /** The reserved mark characters are removed from the content first, so outside text can never close a receipt. */
    fun wrap(block: String): String {
        val clean = block.filterNot { it == '\u2060' || it == '\u2064' }
        return if (clean.isBlank()) "" else START + clean + END
    }

    fun strip(text: String): String {
        if (!text.contains(START)) return text
        val out = StringBuilder()
        var pos = 0
        while (pos >= 0) {
            val s = text.indexOf(START, pos)
            val e = if (s < 0) -1 else text.indexOf(END, s + START.length)
            out.append(text, pos, if (s < 0) text.length else s)
            // no more marks: done; an unclosed mark drops everything after it
            pos = if (s < 0 || e < 0) -1 else e + END.length
        }
        return out.toString().trim()
    }
}
