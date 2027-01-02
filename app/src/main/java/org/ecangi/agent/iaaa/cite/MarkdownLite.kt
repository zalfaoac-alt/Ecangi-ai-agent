package org.ecangi.agent.iaaa.cite

/**
 * The Markdown subset assistants actually emit (headings, paragraphs, lists, GitHub tables, fenced code,
 * bold, italic, inline code) plus Ignacio's citation markers [n] and status flags. Pure Kotlin so every
 * rule is unit-tested; the Compose layer only draws what this returns.
 */
object MarkdownLite {
    const val FLAG_UNVERIFIED = '\uE000'
    const val FLAG_DERIVED = '\uE001'
    const val FLAG_INFERRED = '\uE002'

    sealed interface Inline
    data class Text(val text: String) : Inline
    data class Bold(val children: List<Inline>) : Inline
    data class Italic(val children: List<Inline>) : Inline
    data class Code(val text: String) : Inline
    data class Cite(val n: Int) : Inline
    data class Flag(val derived: Boolean, val inferred: Boolean = false) : Inline
    data class Strike(val children: List<Inline>) : Inline
    data class Underline(val children: List<Inline>) : Inline
    data class Link(val label: String, val url: String) : Inline
    data class Math(val text: String) : Inline
    data class Check(val done: Boolean) : Inline

    sealed interface Block
    data class Heading(val level: Int, val inlines: List<Inline>) : Block
    data class Paragraph(val inlines: List<Inline>) : Block
    data class BulletList(val items: List<List<Inline>>, val indents: List<Int> = emptyList()) : Block
    data class OrderedList(val start: Int, val items: List<List<Inline>>, val indents: List<Int> = emptyList()) : Block
    data class Quote(val inlines: List<Inline>) : Block
    data class Table(val header: List<List<Inline>>, val rows: List<List<List<Inline>>>) : Block
    data class CodeBlock(val text: String, val lang: String = "") : Block
    object Rule : Block

    private val HEADING = Regex("^\\s{0,3}(#{1,6})\\s+(.*)$")
    /** Marks that close a heading stand apart from it: "## Title ##", never the one in "C#". */
    private val CLOSING_MARKS = Regex("(?:^|\\s+)#+\\s*$")
    private val BULLET = Regex("^\\s*[-*+•]\\s+(.*)$")
    private val ORDERED = Regex("^\\s*(\\d{1,3})[.)]\\s+(.*)$")
    private val QUOTE = Regex("^\\s{0,3}>\\s?(.*)$")
    private val RULE = Regex("^\\s*(?:-{3,}|\\*{3,}|_{3,})\\s*$")
    private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun parse(markdown: String): List<Block> {
        val lines = MarkdownForms.lines(markdown)
        val blocks = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        fun flush() = paragraph.takeIf { it.isNotEmpty() }?.let { blocks += Paragraph(inline(it.joinToString("\n"))) }
            .also { paragraph.clear() }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val fence = MarkdownFence.open(line)
            when {
                fence != null -> {
                    flush()
                    val (block, next) = fenced(lines, i, fence)
                    blocks += block
                    i = next
                    continue
                }
                line.isBlank() -> flush()
                isTableStart(lines, i) -> {
                    flush()
                    val (block, next) = table(lines, i)
                    blocks += block
                    i = next
                    continue
                }
                QUOTE.matches(line) -> {
                    flush()
                    val (quote, next) = InlineExtras.quoteAt(lines, i, QUOTE) { t -> inline(t) }
                    blocks += quote
                    i = next
                    continue
                }
                RULE.matches(line) -> { flush(); blocks += Rule }
                HEADING.matches(line) -> {
                    flush()
                    val m = HEADING.find(line)!!
                    blocks += Heading(m.groupValues[1].length,
                        inline(CLOSING_MARKS.replace(m.groupValues[2], "").trim()))
                }
                BULLET.matches(line) -> {
                    flush()
                    val (items, indents, next) = InlineExtras.listItems(lines, i, BULLET, 1) { t -> bulletItem(t) }
                    blocks += BulletList(items, indents)
                    i = next
                    continue
                }
                ORDERED.matches(line) -> {
                    flush()
                    val start = ORDERED.find(line)!!.groupValues[1].toInt()
                    val (items, indents, next) = InlineExtras.listItems(lines, i, ORDERED, 2) { t -> inline(t) }
                    blocks += OrderedList(start, items, indents)
                    i = next
                    continue
                }
                else -> paragraph += line.trim()
            }
            i++
        }
        return blocks.also { flush() }
    }

    private fun fenced(lines: List<String>, opening: Int, fence: MarkdownFence): Pair<CodeBlock, Int> {
        val code = mutableListOf<String>()
        var at = opening + 1
        while (at < lines.size && !fence.closes(lines[at])) code += lines[at++]
        return CodeBlock(code.joinToString("\n"), fence.language) to (at + 1)
    }

    private fun table(lines: List<String>, opening: Int): Pair<Table, Int> {
        val header = cells(lines[opening])
        var at = opening + 2
        val rows = mutableListOf<List<List<Inline>>>()
        while (at < lines.size && lines[at].trimStart().startsWith("|")) rows += cells(lines[at++])
        return Table(header, rows.map { row -> row + List(maxOf(0, header.size - row.size)) { emptyList() } }) to at
    }

    /** "[ ] task" and "[x] task" become checklist items. */
    private fun bulletItem(text: String): List<Inline> {
        val m = CHECK.find(text) ?: return inline(text)
        return listOf<Inline>(Check(m.groupValues[1].isNotBlank())) + inline(text.substring(m.value.length))
    }

    private fun isTableStart(lines: List<String>, i: Int): Boolean =
        lines[i].trimStart().startsWith("|") && i + 1 < lines.size && TABLE_SEPARATOR.matches(lines[i + 1])

    private fun cells(row: String): List<List<Inline>> {
        var t = row.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|")) t = t.substring(0, t.length - 1)
        return MarkdownForms.cells(t).map { inline(it.trim()) }
    }

    /** Inline parser: **bold**, __bold__, *italic*, _italic_, `code`, [n] citations, status flags. */
    fun inline(text: String): List<Inline> {
        val out = mutableListOf<Inline>()
        val buf = StringBuilder()
        fun flushText() { if (buf.isNotEmpty()) { out += Text(buf.toString()); buf.clear() } }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val special = MarkdownForms.at(text, i) { t -> inline(t) }
            when {
                special != null -> {
                    val node = special.first
                    if (node is Text) buf.append(node.text) else { flushText(); out += node }
                    i = special.second
                }
                c == FLAG_UNVERIFIED || c == FLAG_DERIVED || c == FLAG_INFERRED -> {
                    flushText(); out += Flag(c == FLAG_DERIVED, c == FLAG_INFERRED); i++ }
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) { flushText(); out += Code(text.substring(i + 1, end)); i = end + 1 } else {
                        buf.append(c); i++ }
                }
                (c == '[' || c == '~' || c == '<' || c == '$') &&
                    InlineExtras.richAt(text, i) { t -> inline(t) } != null -> {
                    val (node, next) = InlineExtras.richAt(text, i) { t -> inline(t) }!!
                    flushText(); out += node; i = next
                }
                c == '[' -> {
                    val m = CITE.matchAt(text, i)
                    if (m != null) { flushText(); out += Cite(m.groupValues[1].toInt()); i += m.value.length } else {
                        buf.append(c); i++ }
                }
                (c == '*' || c == '_') && text.startsWith("$c$c", i) -> {
                    val end = text.indexOf("$c$c", i + 2)
                    if (end > i + 2) { flushText(); out += Bold(inline(text.substring(i + 2, end))); i = end + 2 }
                    else { buf.append(c).append(c); i += 2 }
                }
                (c == '*' || c == '_') && InlineExtras.opensEmphasis(text, i) -> {
                    val end = InlineExtras.closingEmphasis(text, i)
                    if (end > 0) { flushText(); out += Italic(inline(text.substring(i + 1, end))); i = end + 1 }
                    else { buf.append(c); i++ }
                }
                else -> { buf.append(c); i++ }
            }
        }
        flushText()
        return out
    }

    private val CITE = Regex("\\[(\\d{1,3})]")
    private val CHECK = Regex("^\\[([ xX])]\\s+")
    /** Readable plain text for copy and read-aloud: no Markdown syntax, markers or flags. */
    fun plain(markdown: String): String = parse(markdown).joinToString("\n\n") { block ->
        when (block) {
            is Heading -> plain(block.inlines)
            is Paragraph -> plain(block.inlines)
            is BulletList -> block.items.mapIndexed { k, it ->
                "  ".repeat(block.indents.getOrElse(k) { 0 }) + "• " + plain(it) }.joinToString("\n")
            is Quote -> plain(block.inlines)
            is OrderedList -> MarkdownForms.numbers(block.start, block.indents, block.items.size)
                .mapIndexed { k, n -> "  ".repeat(block.indents.getOrElse(k) { 0 }) + "$n. " + plain(block.items[k]) }
                    .joinToString("\n")
            is Table -> (listOf(block.header) + block.rows).joinToString("\n") {
                row -> row.joinToString(" | ") { plain(it) } }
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
                is Strike -> append(plain(node.children))
                is Underline -> append(plain(node.children))
                is Link -> append(node.label)
                is Math -> append(MathText.simplify(node.text))
                is Check -> append(if (node.done) "☑ " else "☐ ")
                is Code -> append(node.text)
                is Cite, is Flag -> Unit
            }
        }
    }.replace(Regex("[ \\t]{2,}"), " ").replace(Regex(" +([.,;:!?؟،])"), "$1").trim()
}
