package org.ecangi.agent.iaaa.cite

/**
 * TXT-20: the less common ways models write the same thing, so that no raw sign reaches the screen: escaped signs,
 * bold and italic together, pictures by address, formulas on lines of their own, tables without outer bars.
 */
internal object MarkdownForms {
    private const val SIGNS = "\\`*_{}[]()#+-.!|~<>$"
    private val BLOCK_MATH = Regex("\\$\\$([^$]+?)\\$\\$")
    private val ROUND_MATH = Regex("\\\\\\((.+?)\\\\\\)")
    private val SQUARE_MATH = Regex("\\\\\\[(.+?)\\\\]")
    private val PICTURE = Regex("!\\[([^\\]]*)]\\((https?://[^)\\s]+)(?:\\s+\"[^\"]*\")?\\)")
    private val LINK = Regex("\\[([^\\]]+)]\\(((?:https?://|mailto:|tel:)[^)\\s]+)(?:\\s+\"[^\"]*\")?\\)")
    /** ART-19: a download address the model made up; a real file has a card of its own under the answer. */
    private val MADE_UP = Regex("\\[([^\\]]+)]\\((?:(?:sandbox|file|attachment|blob|content):|/|[^()\\s:]+\\." +
        "(?:pdf|docx?|xlsx?|pptx?|csv|zip|png|jpe?g|txt|md|json|html?)\\b)[^)]*\\)", RegexOption.IGNORE_CASE)
    private val ADDRESS = Regex("<(https?://[^>\\s]+)>")
    private val BREAK = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val MATH_LINES = mapOf("$$" to "$$", "\\[" to "\\]")
    private val SEPARATOR = Regex("^\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)+$")
    private val INNER_HEADING = Regex("^#{1,6}\\s+(.*?)\\s*#*$")
    private val INNER_BULLET = Regex("^(\\s*)[-*+]\\s+")

    /** The node that starts at [i] and the index after it, or null when nothing special starts there. */
    fun at(text: String, i: Int, parse: (String) -> List<MarkdownLite.Inline>): Pair<MarkdownLite.Inline, Int>? =
        when (text[i]) {
            '\\' -> math(ROUND_MATH, text, i) ?: math(SQUARE_MATH, text, i) ?: escaped(text, i)
            '$' -> math(BLOCK_MATH, text, i)
            '!' -> PICTURE.matchAt(text, i)?.let {
                MarkdownLite.Link(it.groupValues[1].ifBlank { it.groupValues[2] }, it.groupValues[2]) to it.range.last + 1
            }
            '[' -> link(text, i)
            '<' -> angled(text, i)
            '*', '_' -> boldItalic(text, i, parse)
            else -> null
        }

    private fun link(text: String, i: Int): Pair<MarkdownLite.Inline, Int>? =
        LINK.matchAt(text, i)?.let { MarkdownLite.Link(it.groupValues[1], it.groupValues[2]) to it.range.last + 1 }
            ?: MADE_UP.matchAt(text, i)?.let { MarkdownLite.Text(it.groupValues[1]) to it.range.last + 1 }

    private fun angled(text: String, i: Int): Pair<MarkdownLite.Inline, Int>? =
        ADDRESS.matchAt(text, i)?.let { MarkdownLite.Link(it.groupValues[1], it.groupValues[1]) to it.range.last + 1 }
            ?: BREAK.matchAt(text, i)?.let { MarkdownLite.Text("\n") to it.range.last + 1 }

    private fun escaped(text: String, i: Int): Pair<MarkdownLite.Inline, Int>? =
        text.getOrNull(i + 1)?.takeIf { it in SIGNS }?.let { MarkdownLite.Text(it.toString()) to i + 2 }

    private fun boldItalic(text: String, i: Int, parse: (String) -> List<MarkdownLite.Inline>): Pair<MarkdownLite.Inline, Int>? {
        val mark = text[i].toString().repeat(THREE)
        val end = if (text.startsWith(mark, i)) text.indexOf(mark, i + THREE) else -1
        return if (end <= i + THREE) null
        else MarkdownLite.Bold(listOf(MarkdownLite.Italic(parse(text.substring(i + THREE, end))))) to end + THREE
    }

    /** Lines in the one form the block parser reads: fences, outer bars on tables, a formula on one line. */
    fun lines(markdown: String): List<String> {
        val out = mutableListOf<String>()
        val source = markdown.replace("\r\n", "\n").split('\n')
        var fence: MarkdownFence? = null
        var i = 0
        while (i < source.size) {
            val line = source[i]
            val opening = MarkdownFence.open(line)
            val closing = MATH_LINES[line.trim()]
            val end = if (closing == null || fence != null) -1
                else (i + 1 until source.size).firstOrNull { source[it].trim() == closing } ?: -1
            when {
                fence != null || opening != null -> {
                    fence = MarkdownFence.advance(fence, line)
                    out += line
                }
                end > i + 1 -> out += "$$" + source.subList(i + 1, end).joinToString(" ") { it.trim() } + "$$"
                else -> out += line
            }
            i = if (end > i + 1) end + 1 else i + 1
        }
        return barred(out)
    }

    /** "a | b" over "---|---" is a table too: the outer bars are added to it and to its rows. */
    private fun barred(lines: List<String>): List<String> {
        val out = lines.toMutableList()
        var fence: MarkdownFence? = null
        val code = lines.map { line ->
            val protected = fence != null || MarkdownFence.open(line) != null
            fence = MarkdownFence.advance(fence, line)
            protected
        }
        for (i in 1 until out.size) {
            val bare = SEPARATOR.matches(out[i]) && '|' in out[i - 1] && !out[i - 1].trimStart().startsWith("|")
            if (code[i - 1] || code[i] || !bare) continue
            var row = i - 1
            while (row < out.size && !code[row] && out[row].contains('|') && !out[row].trimStart().startsWith("|")) {
                out[row] = "| " + out[row].trim() + " |"
                row++
            }
        }
        return out
    }

    /** The cells of a table row; a bar that is escaped or inside `code` belongs to its cell. */
    fun cells(row: String): List<String> {
        val out = mutableListOf(StringBuilder())
        var code = false
        row.forEachIndexed { i, c ->
            if (c == '`') code = !code
            if (c == '|' && !code && row.getOrNull(i - 1) != '\\') out += StringBuilder() else out.last().append(c)
        }
        return if (code) row.split('|') else out.map { it.toString() }
    }

    /** A heading or a bullet inside a quotation keeps its meaning without its sign. */
    fun quoted(line: String): String =
        INNER_HEADING.find(line)?.let { "**" + it.groupValues[1] + "**" } ?: INNER_BULLET.replace(line, "$1• ")

    /** The number of each item of a numbered list; every level counts for itself. */
    fun numbers(start: Int, indents: List<Int>, count: Int): List<Int> {
        val next = sortedMapOf<Int, Int>()
        return (0 until count).map { k ->
            val level = indents.getOrElse(k) { 0 }
            next.keys.filter { it > level }.forEach(next::remove)
            val number = next[level] ?: if (next.isEmpty()) start else 1
            next[level] = number + 1
            number
        }
    }

    private const val THREE = 3
}

private fun math(form: Regex, text: String, i: Int): Pair<MarkdownLite.Inline, Int>? =
    form.matchAt(text, i)?.let { MarkdownLite.Math(it.groupValues[1].trim()) to it.range.last + 1 }
