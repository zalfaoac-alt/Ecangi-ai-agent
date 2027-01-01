package org.ecangi.agent.iaaa

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

/**
 * Extracts readable article text after the entire bounded HTTP body is read.
 * Never fetches linked resources or executes scripts.
 */
internal object HtmlTextExtractor {
    data class Result(val text: String, val contentLength: Int, val truncated: Boolean, val contentHash: String,
                      val meta: Map<String, String> = emptyMap())

    private val blockTags = setOf(
        "address", "article", "aside", "blockquote", "dd", "div", "dl", "dt",
        "figcaption", "figure", "h1", "h2", "h3", "h4", "h5", "h6",
        "li", "main", "ol", "p", "pre", "section", "table", "td",
        "th", "tr", "ul"
    )
    private val hiddenStyle = Regex(
        """(?i)(?:^|;)\s*(?:display\s*:\s*none|visibility\s*:\s*(?:hidden|collapse))\s*(?:!important)?\s*(?:;|$)"""
    )

    fun extract(source: String, isHtml: Boolean): Result {
        val document = if (isHtml) Jsoup.parse(source) else null
        // C5.1: what the page says about itself, read before its head is removed. The content hash covers the text only.
        val meta = document?.let(PageMeta::read) ?: emptyMap()
        val fullText = if (document != null) readHtml(document) else normalize(source)
        val limit = SafePublicPageFetcher.MAX_CHARS
        return Result(fullText.take(limit), fullText.length, fullText.length > limit, SourceLedger.sha256(fullText), meta)
    }

    private fun readHtml(document: org.jsoup.nodes.Document): String {
        document.select(
            "script, style, noscript, template, head, nav, footer, header, " +
                "[hidden], [aria-hidden=true], [role=navigation], " +
                ".sr-only, .visually-hidden, .screen-reader-text, .skip-link"
        ).remove()
        document.select("[style]").filter {
            hiddenStyle.containsMatchIn(it.attr("style"))
        }.forEach(Element::remove)

        val main = document.selectFirst("article")
            ?: document.selectFirst("main")
            ?: document.selectFirst("[role=main]")
            ?: document.body()
            ?: return ""
        val output = StringBuilder()
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when (node) {
                    is TextNode -> output.append(node.wholeText)
                    is Element -> when (node.normalName()) {
                        "br" -> output.append('\n')
                        in blockTags -> output.append("\n\n")
                    }
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.normalName() in blockTags) {
                    output.append("\n\n")
                }
            }
        }, main)
        return normalize(output.toString())
    }

    private fun normalize(source: String): String = source
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace('\u00a0', ' ')
        .replace(Regex("""[\t\f\p{Zs}]+"""), " ")
        .replace(Regex(""" *\n *"""), "\n")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()
}
