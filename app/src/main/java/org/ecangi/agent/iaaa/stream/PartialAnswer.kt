package org.ecangi.agent.iaaa.stream

/**
 * Reads the part of a half-written reply that the owner would see. The chat envelope is a JSON object whose
 * "answer" field is the text; while it is still arriving, the string is decoded as far as it goes. Plain text is
 * shown as it is. Nothing is guessed: an incomplete escape simply waits for the next piece.
 */
object PartialAnswer {
    private val ANSWER_KEY = Regex("\"answer\"\\s*:\\s*\"")
    private val LIST_START = Regex("^\\[\\s*(\\{|$)")
    private const val FENCE = "```json"
    private const val HEX = 4
    private const val RADIX = 16

    fun visible(raw: String): String {
        val text = raw.trimStart()
        val body = text.removePrefix(FENCE).removePrefix("```").trimStart()
        return when {
            body.startsWith("{") -> ANSWER_KEY.find(body)?.let { decode(body, it.range.last + 1) } ?: ""
            // An old-format reply is a list of objects, and an opening fence may still turn into an envelope.
            LIST_START.containsMatchIn(body) || FENCE.startsWith(text) -> ""
            else -> text
        }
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
