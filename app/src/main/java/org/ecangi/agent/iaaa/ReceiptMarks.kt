package org.ecangi.agent.iaaa

/**
 * Eagle's own receipts (what a council member or an MCP server said) are shown to the owner but are never fed back
 * to a model, a summary, a suggestion or a backup answer: they are wrapped in invisible marks, and [strip] removes
 * every marked span at the boundaries where text leaves for a model. An unclosed mark removes everything after it.
 */
object ReceiptMarks {
    const val START = "\u2060\u2064\u2060"
    const val END = "\u2064\u2060\u2064"

    fun wrap(block: String): String = if (block.isBlank()) "" else START + block + END

    fun strip(text: String): String {
        if (!text.contains(START)) return text
        val out = StringBuilder()
        var pos = 0
        while (true) {
            val s = text.indexOf(START, pos)
            if (s < 0) { out.append(text, pos, text.length); break }
            out.append(text, pos, s)
            val e = text.indexOf(END, s + START.length)
            if (e < 0) break
            pos = e + END.length
        }
        return out.toString().trim()
    }
}
