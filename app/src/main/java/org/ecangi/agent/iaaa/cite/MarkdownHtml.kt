package org.ecangi.agent.iaaa.cite

/**
 * TXT-24: the copied answer carries its headings, lists, tables and bold words, for a mail or a document that accepts
 * them; the plain words travel beside it for everything else. Text is escaped, and only web addresses become links.
 */
object MarkdownHtml {
    fun of(markdown: String, rtl: Boolean): String =
        MarkdownLite.parse(markdown).joinToString("", "<div dir=\"${if (rtl) "rtl" else "ltr"}\">", "</div>", transform = ::block)

    private fun block(block: MarkdownLite.Block): String = when (block) {
        is MarkdownLite.Heading -> "h${block.level}".let { "<$it>${words(block.inlines)}</$it>" }
        is MarkdownLite.Paragraph -> "<p>${words(block.inlines)}</p>"
        is MarkdownLite.BulletList -> "<ul>${items(block.items)}</ul>"
        is MarkdownLite.OrderedList -> "<ol start=\"${block.start}\">${items(block.items)}</ol>"
        is MarkdownLite.Quote -> "<blockquote>${words(block.inlines)}</blockquote>"
        is MarkdownLite.Table -> "<table border=\"1\">${row(block.header, "th")}" +
            block.rows.joinToString("") { row(it, "td") } + "</table>"
        is MarkdownLite.CodeBlock -> "<pre>${escape(block.text)}</pre>"
        MarkdownLite.Rule -> "<hr>"
    }

    private fun items(all: List<List<MarkdownLite.Inline>>) = all.joinToString("") { "<li>${words(it)}</li>" }

    private fun row(cells: List<List<MarkdownLite.Inline>>, tag: String) =
        cells.joinToString("", "<tr>", "</tr>") { "<$tag>${words(it)}</$tag>" }

    private fun words(inlines: List<MarkdownLite.Inline>): String = inlines.joinToString("") { node ->
        when (node) {
            is MarkdownLite.Text -> escape(node.text).replace("\n", "<br>")
            is MarkdownLite.Bold -> "<b>${words(node.children)}</b>"
            is MarkdownLite.Italic -> "<i>${words(node.children)}</i>"
            is MarkdownLite.Strike -> "<s>${words(node.children)}</s>"
            is MarkdownLite.Underline -> "<u>${words(node.children)}</u>"
            is MarkdownLite.Code -> "<code>${escape(node.text)}</code>"
            is MarkdownLite.Link -> if (!node.url.startsWith("http")) escape(node.label)
                else "<a href=\"${escape(node.url)}\">${escape(node.label)}</a>"
            is MarkdownLite.Math -> escape(MathText.simplify(node.text))
            is MarkdownLite.Check -> if (node.done) "☑ " else "☐ "
            is MarkdownLite.Cite, is MarkdownLite.Flag -> ""
        }
    }

    private fun escape(text: String) =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
