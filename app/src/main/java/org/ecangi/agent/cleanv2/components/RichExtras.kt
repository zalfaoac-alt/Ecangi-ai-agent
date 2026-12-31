package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.ecangi.agent.iaaa.cite.MarkdownForms
import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.ecangi.agent.iaaa.cite.MathText
import org.ecangi.agent.iaaa.cite.NumberDirection

/** Rendering of strike-through, underline, links, maths, checklists, quotes and indented lists. */
internal object RichExtras {
    private val RAW_URL = Regex("https?://[^\\s<>\"\u2066-\u2069]+")
    private val BULLETS = listOf("•", "◦", "▪")
    private const val INDENT_DP = 16
    private const val BULLET_DP = 24
    private const val QUOTE_BAR_DP = 3

    /** Adds the display text and style run for one of the extra inline types. */
    fun extra(
        node: MarkdownLite.Inline, sb: StringBuilder, runs: MutableList<InlineRun>,
        walk: (List<MarkdownLite.Inline>) -> Unit
    ) {
        val start = sb.length
        when (node) {
            is MarkdownLite.Strike -> { walk(node.children); runs += InlineRun(start, sb.length, RunKind.STRIKE) }
            is MarkdownLite.Underline -> { walk(node.children); runs += InlineRun(start, sb.length, RunKind.UNDERLINE) }
            is MarkdownLite.Link -> {
                sb.append(NumberDirection.keep(LinkCare.label(node.label, node.url)))
                runs += InlineRun(start, sb.length, RunKind.LINK, url = node.url)
            }
            is MarkdownLite.Math -> {
                sb.append(MathText.simplify(node.text))
                runs += InlineRun(start, sb.length, RunKind.MATH)
            }
            is MarkdownLite.Check -> sb.append(if (node.done) "☑ " else "☐ ")
            else -> Unit
        }
    }

    /** Plain web addresses inside text, without trailing punctuation, unless already part of a link run. */
    fun rawLinks(laid: LaidText): List<Pair<IntRange, String>> =
        RAW_URL.findAll(laid.text).map { m ->
            val url = closed(m.value)
            (m.range.first until m.range.first + url.length) to url
        }.filter { (range, _) ->
            laid.runs.none { it.kind == RunKind.LINK && it.start <= range.first && range.last < it.end }
        }.toList()

    /** The sentence's own signs are not part of the address, also the Arabic ones; a bracket the address opened is. */
    private fun closed(found: String): String {
        var url = found
        while (url.isNotEmpty()) {
            val last = url.last()
            val opened = last == ')' && url.count { it == '(' } >= url.count { it == ')' }
            if (last !in ENDING || opened) break
            url = url.dropLast(1)
        }
        return url
    }

    private const val ENDING = ".,;:)!?،؛؟»…"

    /** Makes plain web addresses tappable. */
    fun autolink(builder: AnnotatedString.Builder, laid: LaidText, color: Color) {
        rawLinks(laid).forEach { (range, url) ->
            val look = SpanStyle(color = color, textDecoration = TextDecoration.Underline)
            builder.addStyle(look, range.first, range.last + 1)
            builder.addLink(LinkAnnotation.Url(url), range.first, range.last + 1)
        }
    }

    /** Style of one extra run. */
    fun style(builder: AnnotatedString.Builder, run: InlineRun, linkColor: Color) {
        val span = when (run.kind) {
            RunKind.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
            RunKind.UNDERLINE -> SpanStyle(textDecoration = TextDecoration.Underline)
            RunKind.MATH -> SpanStyle(fontFamily = FontFamily.Monospace, fontStyle = FontStyle.Italic)
            else -> SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
        }
        builder.addStyle(span, run.start, run.end)
        if (run.kind == RunKind.LINK) builder.addLink(LinkAnnotation.Url(run.url), run.start, run.end)
    }

    /** Level of each list item (0 when the list does not nest). */
    fun levelOf(block: MarkdownLite.Block, k: Int): Int = when (block) {
        is MarkdownLite.BulletList -> block.indents.getOrElse(k) { 0 }
        is MarkdownLite.OrderedList -> block.indents.getOrElse(k) { 0 }
        else -> 0
    }

    /** Marker drawn before an item: a bullet, a number, or nothing when the item starts with a checkbox. */
    fun markerOf(block: MarkdownLite.Block, k: Int, item: List<MarkdownLite.Inline>): String = when {
        item.firstOrNull() is MarkdownLite.Check -> ""
        block is MarkdownLite.OrderedList -> "${MarkdownForms.numbers(block.start, block.indents, block.items.size)[k]}."
        else -> BULLETS[levelOf(block, k).coerceAtMost(BULLETS.lastIndex)]
    }

    @Composable
    fun listRows(
        block: MarkdownLite.Block, text: (List<MarkdownLite.Inline>) -> AnnotatedString,
        body: TextStyle, dir: (AnnotatedString) -> TextDirection
    ) {
        val items = when (block) {
            is MarkdownLite.BulletList -> block.items
            is MarkdownLite.OrderedList -> block.items
            else -> emptyList()
        }
        items.forEachIndexed { k, item ->
            val check = item.firstOrNull() as? MarkdownLite.Check
            var done by rememberSaveable(item.toString()) { mutableStateOf(check?.done == true) }
            val t = text(if (check == null) item else listOf(MarkdownLite.Check(done)) + item.drop(1))
            val line = Modifier.padding(start = (4 + INDENT_DP * levelOf(block, k)).dp)
            Row(if (check == null) line else line.toggleable(done, role = Role.Checkbox) { done = it }) {
                val style = body.copy(textDirection = dir(t))
                Text(markerOf(block, k, item), style = style, modifier = Modifier.width(BULLET_DP.dp))
                Text(t, style = style)
            }
        }
    }

    @Composable
    fun quote(content: AnnotatedString, body: TextStyle, bar: Color, dir: (AnnotatedString) -> TextDirection) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(QUOTE_BAR_DP.dp).fillMaxHeight().background(bar))
            Text(content, style = body.copy(textDirection = dir(content)), modifier = Modifier.padding(start = 8.dp))
        }
    }
}
