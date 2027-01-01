package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.MarkdownLite.Bold
import org.ecangi.agent.iaaa.cite.MarkdownLite.Italic
import org.ecangi.agent.iaaa.cite.MarkdownLite.Link
import org.ecangi.agent.iaaa.cite.MarkdownLite.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TXT-20: whatever form the model chose, no raw sign reaches the screen. */
class MarkdownFormsTest {
    @Test fun escapedSignsLoseTheirBackslashAndKeepNoMeaning() {
        assertEquals(listOf(Text("5 * 3 * 2 #1 [x]")), MarkdownLite.inline("5 \\* 3 \\* 2 \\#1 \\[x]"))
        assertEquals(listOf(Text("C:\\Users\\eagle")), MarkdownLite.inline("C:\\Users\\eagle"))
    }

    @Test fun boldAndItalicTogether() {
        assertEquals(listOf(Text("a "), Bold(listOf(Italic(listOf(Text("b"))))), Text(" c")),
            MarkdownLite.inline("a ***b*** c"))
        assertEquals(listOf(Text("***open")), MarkdownLite.inline("***open"))
    }

    @Test fun addressesInEveryForm() {
        assertEquals(listOf(Link("خريطة", "https://a.example/m.png")),
            MarkdownLite.inline("![خريطة](https://a.example/m.png)"))
        assertEquals(listOf(Link("https://a.example", "https://a.example")), MarkdownLite.inline("<https://a.example>"))
        assertEquals(listOf(Link("site", "https://a.example")),
            MarkdownLite.inline("[site](https://a.example \"Title\")"))
        assertEquals(listOf(Link("mail", "mailto:a@b.example")), MarkdownLite.inline("[mail](mailto:a@b.example)"))
        assertEquals(listOf(Text("one\ntwo")), MarkdownLite.inline("one<br>two"))
    }

    @Test fun formulasInEveryForm() {
        listOf("\$\$x^2\$\$", "\\(x^2\\)", "\\[x^2\\]", "\$\$\nx^2\n\$\$", "\\[\nx^2\n\\]").forEach {
            assertEquals(it, "x²", MarkdownLite.plain(it))
        }
        assertEquals("السعر \$5 و\$10", MarkdownLite.plain("السعر \$5 و\$10"))
    }

    @Test fun aTableWithoutOuterBarsIsATable() {
        val table = MarkdownLite.parse("نص\n\nA | B\n---|---\n1 | 2\n3 | 4\n\nبعد")[1] as MarkdownLite.Table
        assertEquals("A", MarkdownLite.plain(table.header[0]))
        assertEquals(listOf("3", "4"), table.rows[1].map { MarkdownLite.plain(it) })
        assertTrue(MarkdownLite.parse("this | that").single() is MarkdownLite.Paragraph)
    }

    @Test fun aBarInsideACellStaysInItsCell() {
        val table = MarkdownLite.parse("| a | b |\n|---|---|\n| x \\| y | `p|q` |").single() as MarkdownLite.Table
        assertEquals(listOf("x | y", "p|q"), table.rows[0].map { MarkdownLite.plain(it) })
    }

    @Test fun otherFencesAndCodeStayVerbatim() {
        assertEquals(MarkdownLite.CodeBlock("a | b\n---|---\n$$", "txt"),
            MarkdownLite.parse("~~~txt\na | b\n---|---\n$$\n~~~").single())
        assertEquals(MarkdownLite.CodeBlock("~~~\n\\*", ""), MarkdownLite.parse("```\n~~~\n\\*\n```").single())
    }

    @Test fun aQuotationShowsNoSignsOfItsHeadingsAndBullets() {
        assertEquals("Title\n• one\n• two", MarkdownLite.plain("> ## Title\n> - one\n> * two"))
    }

    @Test fun everyLevelOfANumberedListCountsForItself() {
        assertEquals("1. a\n  1. b\n  2. c\n2. d\n  1. e", MarkdownLite.plain("1. a\n  1. b\n  2. c\n2. d\n  1. e"))
        assertEquals(listOf(3, 4), MarkdownForms.numbers(3, emptyList(), 2))
    }

    @Test fun aVeryLongAnswerIsReadInLinearTime() {
        val part = "## عنوان\n\nنص **مهم** مع [1] و`كود`.\n\n- بند\n- بند\n\n| أ | ب |\n|---|---|\n| 1 | 2 |\n\n"
        val started = System.nanoTime()
        assertEquals(LONG * 4, MarkdownLite.parse(part.repeat(LONG)).size)
        assertTrue((System.nanoTime() - started) / 1_000_000_000 < 10)
    }

    @Test fun aMadeUpDownloadLinkIsNoLink() {
        listOf("[حمّل التقرير](sandbox:/mnt/data/r.pdf)", "[حمّل التقرير](report.docx)", "[حمّل التقرير](/data/x.pdf)")
            .forEach { assertEquals(it, "حمّل التقرير", MarkdownLite.plain(it)) }
        assertTrue(MarkdownLite.parse("[a](https://x.org/r.pdf)").toString().contains("Link("))
        assertEquals("f[a](x)", MarkdownLite.plain("f[a](x)"))
    }

    private companion object { const val LONG = 2_000 }
}
