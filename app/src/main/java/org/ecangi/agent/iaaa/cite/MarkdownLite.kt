package org.ecangi.agent.iaaa.cite

/**
 * The Markdown subset assistants actually emit (headings, paragraphs, lists, GitHub tables, fenced code,
 * bold, italic, inline code) plus Ignacio's citation markers [n] and status flags. Pure Kotlin so every
 * rule is unit-tested; the Compose layer only draws what this returns.
 */
object MarkdownLite {
    const val FLAG_UNVERIFIED = '\uE000'
    const val FLAG_DERIVED = '\uE001'

    sealed interface Inline
    data class Text(val text: String) : Inline
    data class Bold(val children: List<Inline>) : Inline
    data class Italic(val children: List<Inline>) : Inline
    data class Code(val text: String) : Inline
    data class Cite(val n: Int) : Inline
    data class Flag(val derived: Boolean) : Inline

    sealed interface Block
    data class Heading(val level: Int, val inlines: List<Inline>) : Block
    data class Paragraph(val inlines: List<Inline>) : Block
    data class BulletList(val items: List<List<Inline>>) : Block
    data class OrderedList(val start: Int, val items: List<List<Inline>>) : Block
    data class Table(val header: List<List<Inline>>, val rows: List<List<List<Inline>>>) : Block
    data class CodeBlock(val text: String) : Block
    object Rule : Block

    private val HEADING = Regex("^\\s{0,3}(#{1,6})\\s+(.*)$")
    private val BULLET = Regex("^\\s*[-*•]\\s+(.*)$")
    private val ORDERED = Regex("^\\s*(\\d{1,3})[.)]\\s+(.*)$")
    private val RULE = Regex("^\\s*(?:-{3,}|\\*{3,}|_{3,})\\s*$")
    private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    /** Only app-produced annotation may use these private-use status sentinels. */
    internal fun withoutStatusFlags(text: String): String =
        text.filterNot { it == FLAG_UNVERIFIED || it == FLAG_DERIVED }

    fun parseUntrusted(markdown: String): List<Block> = parse(withoutStatusFlags(markdown))

    fun parse(markdown: String): List<Block> {
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val blocks = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) blocks += Paragraph(inline(paragraph.joinToString("\n")))
            paragraph.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.trimStart().startsWith("```") -> {
                    flush()
                    val code = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith("```")) code += lines[i++]
                    blocks += CodeBlock(code.joinToString("\n"))
                }
                line.isBlank() -> flush()
                isTableStart(lines, i) -> {
                    flush()
                    val header = cells(line)
                    i += 2
                    val rows = mutableListOf<List<List<Inline>>>()
                    while (i < lines.size && lines[i].trimStart().startsWith("|")) rows += cells(lines[i++])
                    blocks += Table(header, rows.map { row -> row + List(maxOf(0, header.size - row.size)) { emptyList() } })
                    continue
                }
                RULE.matches(line) -> { flush(); blocks += Rule }
                HEADING.matches(line) -> {
                    flush()
                    val m = HEADING.find(line)!!
                    blocks += Heading(m.groupValues[1].length, inline(m.groupValues[2].trimEnd('#', ' ')))
                }
                BULLET.matches(line) -> {
                    flush()
                    val items = mutableListOf<List<Inline>>()
                    while (i < lines.size && BULLET.matches(lines[i])) items += inline(BULLET.find(lines[i++])!!.groupValues[1])
                    blocks += BulletList(items)
                    continue
                }
                ORDERED.matches(line) -> {
                    flush()
                    val start = ORDERED.find(line)!!.groupValues[1].toInt()
                    val items = mutableListOf<List<Inline>>()
                    while (i < lines.size && ORDERED.matches(lines[i])) items += inline(ORDERED.find(lines[i++])!!.groupValues[2])
                    blocks += OrderedList(start, items)
                    continue
                }
                else -> paragraph += line.trim()
            }
            i++
        }
        flush()
        return blocks
    }

    private fun isTableStart(lines: List<String>, i: Int): Boolean =
        lines[i].trimStart().startsWith("|") && i + 1 < lines.size && TABLE_SEPARATOR.matches(lines[i + 1])

    private fun cells(row: String): List<List<Inline>> {
        var t = row.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|")) t = t.substring(0, t.length - 1)
        return t.split('|').map { inline(it.trim()) }
    }

    /** Inline parser: **bold**, __bold__, *italic*, _italic_, `code`, [n] citations, status flags. */
    fun inline(text: String): List<Inline> {
        val out = mutableListOf<Inline>()
        val buf = StringBuilder()
        fun flushText() { if (buf.isNotEmpty()) { out += Text(buf.toString()); buf.clear() } }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == FLAG_UNVERIFIED || c == FLAG_DERIVED -> { flushText(); out += Flag(c == FLAG_DERIVED); i++ }
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) { flushText(); out += Code(text.substring(i + 1, end)); i = end + 1 } else { buf.append(c); i++ }
                }
                c == '[' -> {
                    val m = CITE.matchAt(text, i)
                    if (m != null) { flushText(); out += Cite(m.groupValues[1].toInt()); i += m.value.length } else { buf.append(c); i++ }
                }
                (c == '*' || c == '_') && text.startsWith("$c$c", i) -> {
                    val end = text.indexOf("$c$c", i + 2)
                    if (end > i + 2) { flushText(); out += Bold(inline(text.substring(i + 2, end))); i = end + 2 }
                    else { buf.append(c).append(c); i += 2 }
                }
                (c == '*' || c == '_') && opensEmphasis(text, i) -> {
                    val end = closingEmphasis(text, i)
                    if (end > 0) { flushText(); out += Italic(inline(text.substring(i + 1, end))); i = end + 1 }
                    else { buf.append(c); i++ }
                }
                else -> { buf.append(c); i++ }
            }
        }
        flushText()
        return out
    }

    private val CITE = Regex("\\[(\\d{1,2})]")

    private fun opensEmphasis(text: String, i: Int): Boolean {
        val next = text.getOrNull(i + 1) ?: return false
        val prev = text.getOrNull(i - 1)
        // "_" inside words (snake_case) and "*" followed by a space are literal.
        return !next.isWhitespace() && (text[i] == '*' || prev == null || !prev.isLetterOrDigit())
    }

    private fun closingEmphasis(text: String, i: Int): Int {
        val mark = text[i]
        var j = i + 1
        while (j < text.length) {
            if (text[j] == mark && !text[j - 1].isWhitespace() &&
                (mark == '*' || j + 1 >= text.length || !text[j + 1].isLetterOrDigit())) return j
            if (text[j] == '\n') return -1
            j++
        }
        return -1
    }

    /** Readable plain text for copy and read-aloud: no Markdown syntax, markers or flags. */
    fun plain(markdown: String): String = parse(markdown).joinToString("\n\n") { block ->
        when (block) {
            is Heading -> plain(block.inlines)
            is Paragraph -> plain(block.inlines)
            is BulletList -> block.items.joinToString("\n") { "• " + plain(it) }
            is OrderedList -> block.items.mapIndexed { k, it -> "${block.start + k}. " + plain(it) }.joinToString("\n")
            is Table -> (listOf(block.header) + block.rows).joinToString("\n") { row -> row.joinToString(" | ") { plain(it) } }
            is CodeBlock -> block.text
            Rule -> "—"
        }
    }.trim()

    fun plain(inlines: List<Inline>): String = buildString {
        inlines.forEach { node ->
            when (node) {
                is Text -> append(node.text)
                is Bold -> append(plain(node.children))
                is Italic -> append(plain(node.children))
                is Code -> append(node.text)
                is Cite, is Flag -> Unit
            }
        }
    }.replace(Regex("[ \\t]{2,}"), " ").replace(Regex(" +([.,;:!?؟،])"), "$1").trim()
}
