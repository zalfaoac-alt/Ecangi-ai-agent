package org.ecangi.agent.iaaa.stream

/**
 * Reads the part of a half-written reply that the owner would see. The chat envelope is a JSON object whose
 * "answer" field is the text; while it is still arriving, the string is decoded as far as it goes. Plain text is
 * shown as it is. Nothing is guessed: an incomplete escape simply waits for the next piece.
 */
object PartialAnswer {
    private val LIST_START = Regex("^\\[\\s*(\\{|$)")
    private const val ANSWER = "answer"
    private val NAMED = Regex("\\s*:")
    private const val FENCE = "```json"
    private const val HEX = 4
    private const val RADIX = 16

    fun visible(raw: String): String {
        val text = raw.trimStart()
        val body = text.removePrefix(FENCE).removePrefix("```").trimStart()
        val visible = when {
            body.startsWith("{") -> answerStart(body)?.let { decode(body, it) } ?: ""
            // An old-format reply is a list of objects, and an opening fence may still turn into an envelope.
            LIST_START.containsMatchIn(body) || FENCE.startsWith(text) ||
                (text.startsWith(FENCE) && body.isEmpty()) -> ""
            else -> text
        }
        return completeUnicodePrefix(visible)
    }

    /** A JSON escape can finish a high surrogate before its matching low surrogate arrives. */
    private fun completeUnicodePrefix(text: String): String {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate()) {
                if (text.getOrNull(i + 1)?.isLowSurrogate() != true) return text.take(i)
                i += 2
            } else {
                if (c.isLowSurrogate()) return text.take(i)
                i++
            }
        }
        return text
    }

    /**
     * Where the words of the envelope's own "answer" begin, or null. An "answer" inside another part of the envelope
     * (its notes, its sources) is not the answer, exactly as in the finished reply.
     */
    private fun answerStart(text: String): Int? {
        var depth = 0
        var key: String? = null
        var i = 0
        var found: Int? = null
        while (i < text.length) {
            when (text[i]) {
                '{', '[' -> { depth++; key = null }
                '}', ']' -> { depth--; if (depth == 0) return found }
                ',' -> key = null
                '"' -> {
                    val end = closing(text, i + 1)
                    val named = depth == 1 && key == null && end != null && NAMED.matchesAt(text, end + 1)
                    if (named) key = decode(text, i + 1) else if (depth == 1 && key == ANSWER) found = i + 1
                    if (end == null) return found
                    i = end
                }
            }
            i++
        }
        return found
    }

    /** The quotation mark that ends the string starting at [from], or null while it is still being written. */
    private fun closing(text: String, from: Int): Int? {
        var i = from
        while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
        return i.takeIf { it < text.length }
    }

    private fun decode(text: String, from: Int): String {
        val out = StringBuilder()
        var i = from
        while (i in text.indices && text[i] != '"') {
            val step = if (text[i] == '\\') escape(text, i, out) else plain(text[i], out)
            i = if (step == 0) -1 else i + step
        }
        return out.toString()
    }

    private fun plain(char: Char, out: StringBuilder): Int {
        out.append(char)
        return 1
    }

    /** Appends the character of the escape at [at] and returns its length, or 0 when it is not complete yet. */
    private fun escape(text: String, at: Int, out: StringBuilder): Int {
        val code = text.getOrNull(at + 1)
        return when (code) {
            null -> 0
            'u' -> unicode(text, at, out)
            else -> {
                out.append(simple(code))
                2
            }
        }
    }

    private fun simple(code: Char): Char = when (code) {
        'n' -> '\n'
        't' -> '\t'
        'r' -> '\r'
        'b' -> '\b'
        'f' -> '\u000C'
        else -> code
    }

    private fun unicode(text: String, at: Int, out: StringBuilder): Int {
        val digits = text.substring(minOf(at + 2, text.length), minOf(at + 2 + HEX, text.length))
        val value = digits.takeIf { it.length == HEX }?.toIntOrNull(RADIX) ?: return 0
        out.append(value.toChar())
        return 2 + HEX
    }
}
