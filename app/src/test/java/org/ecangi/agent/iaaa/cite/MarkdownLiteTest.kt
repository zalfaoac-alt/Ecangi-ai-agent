package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.MarkdownLite.Bold
import org.ecangi.agent.iaaa.cite.MarkdownLite.BulletList
import org.ecangi.agent.iaaa.cite.MarkdownLite.Cite
import org.ecangi.agent.iaaa.cite.MarkdownLite.Code
import org.ecangi.agent.iaaa.cite.MarkdownLite.CodeBlock
import org.ecangi.agent.iaaa.cite.MarkdownLite.Flag
import org.ecangi.agent.iaaa.cite.MarkdownLite.Heading
import org.ecangi.agent.iaaa.cite.MarkdownLite.Italic
import org.ecangi.agent.iaaa.cite.MarkdownLite.OrderedList
import org.ecangi.agent.iaaa.cite.MarkdownLite.Paragraph
import org.ecangi.agent.iaaa.cite.MarkdownLite.Table
import org.ecangi.agent.iaaa.cite.MarkdownLite.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownLiteTest {
    @Test fun inlineBoldItalicCodeAndCitations() {
        assertEquals(listOf(Text("Pay "), Bold(listOf(Text("780 USD"))), Text(" per month "), Cite(1), Text(".")),
            MarkdownLite.inline("Pay **780 USD** per month [1]."))
        assertEquals(listOf(Italic(listOf(Text("note"))), Text(" and "), Code("x_y"), Text(" snake_case stays")),
            MarkdownLite.inline("*note* and `x_y` snake_case stays"))
    }

    @Test fun unmatchedMarkersStayLiteral() {
        assertEquals(listOf(Text("5 * 3 = 15 and **open")), MarkdownLite.inline("5 * 3 = 15 and **open"))
        assertEquals(listOf(Text("[source] and [1234]")), MarkdownLite.inline("[source] and [1234]"))
    }

    @Test fun flagsBecomeFlagNodes() {
        assertEquals(listOf(Text("A "), Flag(false), Text(" B "), Flag(true)),
            MarkdownLite.inline("A ${MarkdownLite.FLAG_UNVERIFIED} B ${MarkdownLite.FLAG_DERIVED}"))
    }

    @Test fun headingsParagraphsAndLists() {
        val blocks = MarkdownLite.parse("## Results\nFirst line\nsecond line\n\n- one\n- two\n\n3. three\n4. four")
        assertEquals(Heading(2, listOf(Text("Results"))), blocks[0])
        assertEquals(Paragraph(listOf(Text("First line\nsecond line"))), blocks[1])
        assertEquals(BulletList(listOf(listOf(Text("one")), listOf(Text("two")))), blocks[2])
        assertEquals(OrderedList(3, listOf(listOf(Text("three")), listOf(Text("four")))), blocks[3])
    }

    @Test fun pipeTableWithCitationInCellAndShortRowPadded() {
        val blocks = MarkdownLite.parse("| City | People |\n|---|:---:|\n| Beirut | 2.4 million [1] |\n| Tripoli |")
        val table = blocks.single() as Table
        assertEquals(listOf(listOf(Text("City")), listOf(Text("People"))), table.header)
        assertEquals(listOf(listOf(Text("Beirut")), listOf(Text("2.4 million "), Cite(1))), table.rows[0])
        assertEquals(listOf(listOf(Text("Tripoli")), emptyList<MarkdownLite.Inline>()), table.rows[1])
    }

    @Test fun pipeLineWithoutSeparatorIsAParagraph() {
        assertTrue(MarkdownLite.parse("| not a table").single() is Paragraph)
    }

    @Test fun fencedCodeIsKeptVerbatim() {
        assertEquals(CodeBlock("val a = **b**\n[1]", "kotlin"),
            MarkdownLite.parse("```kotlin\nval a = **b**\n[1]\n```").single())
    }

    @Test fun plainTextHasNoSyntaxMarkersOrFlags() {
        val md = "## Title\n**Bold** text " +
            "[1] ${MarkdownLite.FLAG_UNVERIFIED}.\n\n- item *one*\n\n| A | B |\n|---|---|\n| 1 | 2 [2] |"
        assertEquals("Title\n\nBold text.\n\n• item one\n\nA | B\n1 | 2", MarkdownLite.plain(md))
    }

    @Test fun aHeadingKeepsASignThatBelongsToItsName() {                     // TXT-02
        fun title(text: String) = MarkdownLite.plain(
            (MarkdownLite.parse(text).single() as MarkdownLite.Heading).inlines)
        assertEquals("C#", title("# C#"))
        assertEquals("F# and C#", title("## F# and C# ##"))
        assertEquals("Title", title("### Title ###"))
    }

    @Test fun nestedNumbersStartAgainAndTheOuterCountGoesOn() {               // TXT-07, TXT-09
        val list = MarkdownLite.parse(
            "1. root\n  1. child\n  2. second\n2. next\n  1. other").single() as MarkdownLite.OrderedList
        assertEquals(listOf(1, 1, 2, 2, 1), MarkdownForms.numbers(list.start, list.indents, list.items.size))
        assertEquals("1. root\n  1. child\n2. next", MarkdownLite.plain("1. root\n  1. child\n2. next"))
    }

    @Test fun anEscapedBarStaysInItsCellAndNoCellIsLost() {                   // TXT-10
        val table = MarkdownLite.parse("| A | B |\n| --- | --- |\n| a\\|b | c |").single() as MarkdownLite.Table
        assertEquals(listOf("a|b", "c"), table.rows.single().map { MarkdownLite.plain(it) })
    }
}
