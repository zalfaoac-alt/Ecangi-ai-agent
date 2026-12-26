package org.ecangi.agent.iaaa.cite

/** Inline forms beyond bold, italic and code: links, strike, underline and formulas; plus list nesting. */
internal object InlineExtras {
    private val LINK = Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)")
    private val MATH = Regex("""\$([^$\n]+?)\$""")
    private const val SIDE = "[-(]*(?:[0-9.,]+|[A-Za-z]{1,2})(?:[A-Za-z](?![A-Za-z]))?[)!']*"
    private val SIMPLE_MATH = Regex("$SIDE(?:\\s*[-+*/=<>≤≥≠≈×÷·]+\\s*$SIDE)*")
    private val UNKNOWN = Regex("[A-Za-z]")
    private const val MAX_INDENT = 3

    /** Nesting level of a list line: two spaces per level, at most three levels. */
    fun indentOf(line: String): Int = (line.length - line.trimStart().length).div(2).coerceAtMost(MAX_INDENT)

    /** A link, ~~strike~~, <u>underline</u> or $math$ starting at [i] and the index after it; null for plain text. */
    fun richAt(text: String, i: Int, parse: (String) -> List<MarkdownLite.Inline>): Pair<MarkdownLite.Inline, Int>? =
        when (text[i]) {
            '[' -> LINK.matchAt(text, i)?.let { m ->
                MarkdownLite.Link(m.groupValues[1], m.groupValues[2]) to i + m.value.length
            }
            '~' -> pairedAt(text, i, "~~", "~~")?.let { (inner, next) -> MarkdownLite.Strike(parse(inner)) to next }
            '<' -> pairedAt(text, i, "<u>", "</u>")?.let { (inner, next) ->
                MarkdownLite.Underline(parse(inner)) to next
            }
            '$' -> MATH.matchAt(text, i)?.takeIf { text.getOrNull(i + it.value.length)?.isDigit() != true &&
                looksLikeMath(it.groupValues[1]) }
                ?.let { MarkdownLite.Math(it.groupValues[1]) to i + it.value.length }
            else -> null
        }

    private fun pairedAt(text: String, i: Int, open: String, close: String): Pair<String, Int>? {
        val end = if (text.startsWith(open, i)) text.indexOf(close, i + open.length) else -1
        return if (end > i + open.length) text.substring(i + open.length, end) to end + close.length else null
    }

    /**
     * "$5 and $10" is money, not math: a formula has no edge spaces and contains a backslash, ^ or _, or it is an
     * unknown such as x, alone or with numbers and signs between two sides that are both there.
     */
    private fun looksLikeMath(body: String): Boolean = !body.first().isWhitespace() && !body.last().isWhitespace() &&
        (body.any { it == '\\' || it == '^' || it == '_' } || (SIMPLE_MATH.matches(body) && UNKNOWN.containsMatchIn(body)))

    /** Consecutive lines matching [pattern]: items (text from [group]), nesting levels, next index. */
    fun listItems(
        lines: List<String>, from: Int, pattern: Regex, group: Int, item: (String) -> List<MarkdownLite.Inline>
    ): Triple<List<List<MarkdownLite.Inline>>, List<Int>, Int> {
        val items = mutableListOf<List<MarkdownLite.Inline>>()
        val indents = mutableListOf<Int>()
        var i = from
        while (i < lines.size && pattern.matches(lines[i])) {
            indents += indentOf(lines[i])
            items += item(pattern.find(lines[i])!!.groupValues[group])
            i++
        }
        return Triple(items, if (indents.any { it != 0 }) indents else emptyList(), i)
    }

    /** A block quote made of consecutive "> text" lines, and the index after it. */
    fun quoteAt(
        lines: List<String>, from: Int, pattern: Regex, parse: (String) -> List<MarkdownLite.Inline>
    ): Pair<MarkdownLite.Quote, Int> {
        val quoted = mutableListOf<String>()
        var i = from
        while (i < lines.size && pattern.matches(lines[i])) quoted +=
            MarkdownForms.quoted(pattern.find(lines[i++])!!.groupValues[1])
        return MarkdownLite.Quote(parse(quoted.joinToString("\n"))) to i
    }

    /** A "*" or "_" opens emphasis unless it is inside a word (snake_case) or followed by a space. */
    fun opensEmphasis(text: String, i: Int): Boolean {
        val next = text.getOrNull(i + 1) ?: return false
        val prev = text.getOrNull(i - 1)
        return !next.isWhitespace() && (text[i] == '*' || prev == null || !prev.isLetterOrDigit())
    }

    /** Index of the mark that closes the emphasis opened at [i], or -1 when the line ends first. */
    fun closingEmphasis(text: String, i: Int): Int {
        val mark = text[i]
        var j = i + 1
        while (j < text.length && text[j] != '\n') {
            val closes = text[j] == mark && !text[j - 1].isWhitespace() &&
                (mark == '*' || j + 1 >= text.length || !text[j + 1].isLetterOrDigit())
            if (closes) return j
            j++
        }
        return -1
    }
}
