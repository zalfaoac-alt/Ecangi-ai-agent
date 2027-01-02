package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.ecangi.agent.iaaa.cite.SourceGroups
import org.junit.Assert.assertEquals
import org.junit.Test

class RichAnswerTest {
    private fun lay(md: String) = layoutInlines(MarkdownLite.inline(md), "Not verified", "from sources above")

    @Test fun boldCitationAndFlagBecomeRunsOverVisibleText() {
        val laid = lay("Pay **780 USD** [1]. Later 900. ${MarkdownLite.FLAG_UNVERIFIED}")
        assertEquals("Pay 780 USD [1]. Later 900. ⚠ Not verified", laid.text)
        assertEquals(listOf(InlineRun(4, 11, RunKind.BOLD), InlineRun(12, 15, RunKind.CITE, 1),
            InlineRun(28, 42, RunKind.UNVERIFIED)), laid.runs)
    }

    @Test fun nestedItalicInsideBoldAndDerivedFlagGetsASpace() {
        val laid = lay("**a _b_**${MarkdownLite.FLAG_DERIVED}")
        assertEquals("a b ↑ from sources above", laid.text)
        assertEquals(listOf(InlineRun(2, 3, RunKind.ITALIC), InlineRun(0, 3, RunKind.BOLD),
            InlineRun(4, 24, RunKind.DERIVED)), laid.runs)
    }

    @Test fun tableColumnsShareOneWidthPerColumn() {
        val table = MarkdownLite.parse(
            "| City | Population (2025) |\n|---|---|\n| Beirut | 2.4 million [1] |").single() as MarkdownLite.Table
        assertEquals(listOf(72, 160), tableColumnWidthsDp(table))
        assertEquals(240, tableColumnWidthsDp(MarkdownLite.parse(
            "| ${"x".repeat(90)} |\n|---|").single() as MarkdownLite.Table).single())
    }

    @Test fun aFlaggedCellIsWideEnoughForItsLabel() {
        val table = MarkdownLite.parse(
            "| City | People |\n|---|---|\n| Tyre ${MarkdownLite.FLAG_UNVERIFIED} | 2 |").single() as MarkdownLite.Table
        assertEquals((4 + FLAG_LABEL_CHARS) * 8 + 24, tableColumnWidthsDp(table)[0])
    }

    @Test fun sourceLineListsAllNumbersThenShortUrl() {
        assertEquals("[1][2] en.wikipedia.org/wiki/Lebanon",
            sourceLineText(SourceGroups.Group("https://en.wikipedia.org/wiki/Lebanon", listOf(1, 2))))
    }

    @Test fun arabicAnswersReadRightToLeftEvenWhenALineStartsWithLatinOrDigits() {
        assertEquals(true, isRightToLeft("**Ottawa** هي عاصمة كندا [1]."))
        assertEquals(true, isRightToLeft("2024: بلغ عدد السكان 5.8 مليون نسمة"))
        assertEquals(true, isRightToLeft("| البلد | السكان |\n|---|---|\n| لبنان | 5.8 M |"))
    }

    @Test fun addressesNamesAndCodeDoNotTurnAnArabicAnswerAround() {
        listOf("القيمة هنا https://oil.example/a/2026/prices في السطر",
            "راسل sales.department@oil-company.example اليوم",
            "اشتر Samsung Galaxy S24 Ultra من المتجر",
            "شغّل هذا:\n```\nfun main() { println(value) }\nreturn first second third\n```")
            .forEach { assertEquals(it, true, isRightToLeft(it)) }
        assertEquals(false, isRightToLeft("سوق is the Arabic word for a market in the old town"))
        assertEquals(false, isRightToLeft("See https://oil.example/a for the price"))
    }

    @Test fun englishAndFrenchAnswersAndNumbersAloneReadLeftToRight() {
        assertEquals(false, isRightToLeft("Ottawa is the capital of Canada (أوتاوا)."))
        assertEquals(false, isRightToLeft("La capitale du Canada est Ottawa."))
        assertEquals(false, isRightToLeft("5,800,000 | 10,452"))
    }

    @Test fun sourceNotesAppearOnlyWhenThereIsSomethingToSay() {
        val s = org.ecangi.agent.iaaa.cite.SourceGroups.Support.entries.associateWith { sourceNotes(it, false).size }
        org.junit.Assert.assertEquals(listOf(0, 1, 1, 1, 0), s.values.toList())
        org.junit.Assert.assertEquals(1, sourceNotes(org.ecangi.agent.iaaa.cite.SourceGroups.Support.OVERLAP, false)
            .size)
        org.junit.Assert.assertEquals(1, sourceNotes(org.ecangi.agent.iaaa.cite.SourceGroups.Support.SEVERAL,
            true).size)
    }
}
