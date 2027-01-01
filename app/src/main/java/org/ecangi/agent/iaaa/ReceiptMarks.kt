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
        while (pos < text.length) {
            val start = text.indexOf(START, pos)
            out.append(text, pos, if (start < 0) text.length else start)
            if (start < 0) break
            pos = start + START.length
            var depth = 1
            // Consume the entire marked span even if malformed input nests another receipt.
            // An unclosed inner or outer span drops the rest, never exposes part of a receipt.
            while (depth > 0) {
                if (pos >= text.length) return out.toString().trim()
                when {
                    text.startsWith(START, pos) -> { depth++; pos += START.length }
                    text.startsWith(END, pos) -> { depth--; pos += END.length }
                    else -> pos++
                }
            }
        }
        return out.toString().trim()
    }
}
