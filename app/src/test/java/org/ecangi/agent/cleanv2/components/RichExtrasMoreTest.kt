package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.LinkAnnotation
import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.ecangi.agent.iaaa.cite.MathText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RichExtrasMoreTest {
    private val walkText: (StringBuilder) -> (List<MarkdownLite.Inline>) -> Unit = { sb ->
        { kids -> kids.forEach { if (it is MarkdownLite.Text) sb.append(it.text) } }
    }

    private fun runOf(node: MarkdownLite.Inline, prefix: String = ""): Pair<String, List<InlineRun>> {
        val sb = StringBuilder(prefix)
        val runs = mutableListOf<InlineRun>()
        RichExtras.extra(node, sb, runs, walkText(sb))
        return sb.toString() to runs
    }

    @Test fun strikeAndUnderlineWalkTheirChildrenAndMarkTheRange() {
        val (strikeText, strike) = runOf(MarkdownLite.Strike(listOf(MarkdownLite.Text("old"))), "a ")
        assertEquals("a old", strikeText)
        assertEquals(listOf(InlineRun(2, 5, RunKind.STRIKE)), strike)
        val (underText, under) = runOf(MarkdownLite.Underline(listOf(MarkdownLite.Text("key"))))
        assertEquals("key", underText)
        assertEquals(listOf(InlineRun(0, 3, RunKind.UNDERLINE)), under)
    }

    @Test fun aLinkShowsItsLabelAndKeepsItsAddress() {
        val (text, runs) = runOf(MarkdownLite.Link("site", "https://a.example"), "see ")
        assertEquals("see site", text)
        assertEquals(listOf(InlineRun(4, 8, RunKind.LINK, url = "https://a.example")), runs)
    }

    @Test fun mathIsSimplifiedForDisplay() {
        val (text, runs) = runOf(MarkdownLite.Math("\\frac{1}{2}"))
        assertEquals("(1)/(2)", text)
        assertEquals(MathText.simplify("\\frac{1}{2}"), text)
        assertEquals(listOf(InlineRun(0, text.length, RunKind.MATH)), runs)
    }

    @Test fun checkboxesAddOnlyTheirSymbolAndPlainTextAddsNothing() {
        assertEquals("☑ " to emptyList<InlineRun>(), runOf(MarkdownLite.Check(true)))
        assertEquals("☐ " to emptyList<InlineRun>(), runOf(MarkdownLite.Check(false)))
        assertEquals("x" to emptyList<InlineRun>(), runOf(MarkdownLite.Text("ignored"), "x"))
    }

    @Test fun eachRunKindGetsItsOwnLook() {
        fun styled(kind: RunKind): List<AnnotatedString.Range<SpanStyle>> {
            val builder = AnnotatedString.Builder("0123456789")
            RichExtras.style(builder, InlineRun(2, 6, kind), Color.Blue)
            return builder.toAnnotatedString().spanStyles
        }
        assertEquals(TextDecoration.LineThrough, styled(RunKind.STRIKE).single().item.textDecoration)
        assertEquals(TextDecoration.Underline, styled(RunKind.UNDERLINE).single().item.textDecoration)
        val math = styled(RunKind.MATH).single()
        assertEquals(FontFamily.Monospace, math.item.fontFamily)
        assertEquals(FontStyle.Italic, math.item.fontStyle)
        assertEquals(2, math.start)
        assertEquals(6, math.end)
    }

    @Test fun aLinkRunIsColouredUnderlinedAndTappable() {
        val builder = AnnotatedString.Builder("go to site now")
        RichExtras.style(builder, InlineRun(6, 10, RunKind.LINK, url = "https://a.example"), Color.Red)
        val built = builder.toAnnotatedString()
        val span = built.spanStyles.single()
        assertEquals(Color.Red, span.item.color)
        assertEquals(TextDecoration.Underline, span.item.textDecoration)
        val link = built.getLinkAnnotations(0, built.length).single()
        assertEquals("https://a.example", (link.item as LinkAnnotation.Url).url)
        assertEquals(6, link.start)
        assertEquals(10, link.end)
    }

    @Test fun plainAddressesBecomeTappableWithoutTheirTrailingPunctuation() {
        val laid = LaidText("see https://a.example/x), then", emptyList())
        val builder = AnnotatedString.Builder(laid.text)
        RichExtras.autolink(builder, laid, Color.Green)
        val built = builder.toAnnotatedString()
        val span = built.spanStyles.single()
        assertEquals(4, span.start)
        assertEquals(4 + "https://a.example/x".length, span.end)
        assertEquals(Color.Green, span.item.color)
        val link = built.getLinkAnnotations(0, built.length).single()
        assertEquals("https://a.example/x", (link.item as LinkAnnotation.Url).url)
    }

    @Test fun aTextWithoutAddressesIsLeftAlone() {
        val laid = LaidText("nothing to see", emptyList())
        val builder = AnnotatedString.Builder(laid.text)
        RichExtras.autolink(builder, laid, Color.Green)
        assertTrue(builder.toAnnotatedString().spanStyles.isEmpty())
        assertTrue(RichExtras.rawLinks(laid).isEmpty())
    }

    @Test fun severalAddressesAreFoundAndOnlyLinkRunsHideThem() {
        val text = "a http://x.example. b https://y.example/p?q=1! c"
        val plain = RichExtras.rawLinks(LaidText(text, emptyList()))
        assertEquals(listOf("http://x.example", "https://y.example/p?q=1"), plain.map { it.second })
        val start = text.indexOf("http://")
        val covered = LaidText(text, listOf(InlineRun(start, start + 17, RunKind.LINK, url = "u")))
        assertEquals(listOf("https://y.example/p?q=1"), RichExtras.rawLinks(covered).map { it.second })
        val bold = LaidText(text, listOf(InlineRun(start, start + 17, RunKind.BOLD)))
        assertEquals(2, RichExtras.rawLinks(bold).size)
    }

    @Test fun levelsAndMarkersFallBackSafely() {
        val bullets = MarkdownLite.BulletList(listOf(listOf(MarkdownLite.Text("a"))), listOf(2))
        assertEquals(2, RichExtras.levelOf(bullets, 0))
        assertEquals(0, RichExtras.levelOf(bullets, 5))
        assertEquals("▪", RichExtras.markerOf(bullets, 0, bullets.items[0]))   // TXT-09: each level has its own bullet
        assertEquals(listOf("•", "◦"), listOf(0, 1).map {
            RichExtras.markerOf(bullets.copy(indents = listOf(it)), 0, bullets.items[0]) })
        val ordered = MarkdownLite.OrderedList(7, listOf(listOf(MarkdownLite.Text("a"))), listOf(1))
        assertEquals(1, RichExtras.levelOf(ordered, 0))
        assertEquals("7.", RichExtras.markerOf(ordered, 0, ordered.items[0]))
        val paragraph = MarkdownLite.Paragraph(listOf(MarkdownLite.Text("p")))
        assertEquals(0, RichExtras.levelOf(paragraph, 0))
        assertEquals("", RichExtras.markerOf(ordered, 0, listOf(MarkdownLite.Check(true))))
    }

    /** Half an address opens another page or none: a bracket of its own stays, the sentence's signs do not. */
    @Test fun anAddressKeepsItsOwnBracketsAndLosesTheArabicSigns() {
        fun link(text: String) = RichExtras.rawLinks(LaidText(text, emptyList())).single().second
        assertEquals("https://a.example/Eagle_(bird)", link("انظر https://a.example/Eagle_(bird)."))
        assertEquals("https://a.example/Eagle_(bird)", link("(https://a.example/Eagle_(bird))"))
        assertEquals("https://a.example/x", link("هل قرأت https://a.example/x؟"))
        assertEquals("https://a.example/x", link("https://a.example/x، ثم"))
    }
}
