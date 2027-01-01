package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordBlocksTest {
    private fun p(text: String, inside: String = "") =
        "<w:p w:rsid=\"1\"><w:pPr>$inside</w:pPr><w:r><w:t xml:space=\"preserve\">$text</w:t></w:r></w:p>"

    @Test fun headingsListsTablesAndWordsKeepTheirOrder() {
        val cell = { s: String -> "<w:tc><w:tcPr/>${p(s)}</w:tc>" }
        val xml = "<w:body>" + p("العنوان", "<w:pStyle w:val=\"Heading1\"/>") + p("نص &amp; نص") +
            p("بند", "<w:numPr><w:ilvl w:val=\"0\"/></w:numPr>") +
            "<w:tbl><w:tblPr/><w:tr>${cell("الصنف")}${cell("السعر")}</w:tr><w:tr>${cell("قلم")}${cell("")}</w:tr></w:tbl>" + p("") + p("خاتمة") + "</w:body>"
        assertEquals(listOf(WordBlock.Heading(1, "العنوان"), WordBlock.Paragraph("نص & نص"), WordBlock.Item("بند"),
            WordBlock.Table(listOf(listOf("الصنف", "السعر"), listOf("قلم", ""))), WordBlock.Paragraph("خاتمة")),
            WordBlocks.of(xml))
    }

    @Test fun aTableInsideATableStaysInItsCellAndBreaksAreKept() {
        val inner = "<w:tbl><w:tr><w:tc>${p("داخل")}</w:tc></w:tr></w:tbl>"
        val xml = "<w:tbl><w:tr><w:tc>${p("خارج")}$inner</w:tc></w:tr></w:tbl><w:p><w:r><w:t>a</w:t><w:br/><w:t>b</w:t></w:r></w:p>"
        assertEquals(listOf(WordBlock.Table(listOf(listOf("خارج\nداخل"))), WordBlock.Paragraph("a\nb")),
            WordBlocks.of(xml))
    }

    @Test fun pagesNeverCutABlockOrLoseOne() {
        val blocks = (1..50).map { WordBlock.Paragraph("x".repeat(100)) } + WordBlock.Paragraph("y".repeat(5000))
        val pages = WordBlocks.pages(blocks, 1000)
        assertEquals(blocks, pages.flatten())
        assertEquals(6, pages.size)
        assertTrue(WordBlocks.pages(emptyList(), 10).isEmpty())
    }
}
