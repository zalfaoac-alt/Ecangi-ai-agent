package org.ecangi.agent.iaaa.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePiecesTest {
    private fun page(id: String, text: String) = DeepResearchEngine.Page(id, "https://x.org/$id", text)

    @Test fun nothingOfALongPageIsLostAndItIsCutWhereAParagraphEnds() {
        val text = (1..60).joinToString("\n\n") { "Paragraph $it " + "word ".repeat(20).trim() + "." }
        val groups = PagePieces.of(listOf(page("a", text)), size = 1_000)
        assertEquals(text, groups.flatten().joinToString("") { it.text })
        assertTrue(groups.size > 5 && groups.flatten().all { it.text.length <= 1_000 && it.sourceId == "a" })
        assertTrue(groups.drop(1).all { it.first().text.trimStart().startsWith("Paragraph") })
    }

    @Test fun shortPagesShareOneReading() {
        val groups = PagePieces.of(listOf(page("a", "x".repeat(400)), page("b", "y".repeat(400)),
            page("c", "z".repeat(400))), size = 1_000)
        assertEquals(listOf(listOf("a", "b"), listOf("c")), groups.map { g -> g.map { it.sourceId } })
        assertTrue(PagePieces.of(emptyList()).isEmpty())
    }

    @Test fun theLinesAroundAQuoteAreWholeWords() {
        val quote = "The plant made 5 MW."
        val text = "before ".repeat(100) + quote + " after".repeat(100)
        val around = PagePieces.around(text, quote)
        assertTrue(around.startsWith("before ") && around.endsWith(" after") && quote in around && around.length < 800)
        assertEquals("", PagePieces.around(text, "not there"))
        assertEquals(quote, PagePieces.around(quote, quote))
    }

    /** Dot M5-06: a quote that stands twice is shown where it is said first. */
    @Test fun aRepeatedQuoteIsShownWhereItIsSaidFirst() {
        val quote = "The plant made 5 MW."
        val around = PagePieces.around("In Tyre. $quote " + "word ".repeat(300) + "In Zahle. " + quote, quote)
        assertTrue(around, "Tyre" in around && "Zahle" !in around)
    }

    /**
     * Dot M5-03, M5-04: a page that fits exactly shares the reading, and a paragraph's end is a better cut than a
     * line's.
     */
    @Test fun theLastRoomIsUsedAndAParagraphIsNotCutAtALineWhenItsEndIsNear() {
        val exact = PagePieces.of(listOf(page("a", "x".repeat(400)), page("b", "y".repeat(600))), size = 1_000)
        assertEquals(1, exact.size)
        val text = "a".repeat(700) + "\n\n" + "b".repeat(200) + "\n" + "c".repeat(300)
        assertTrue(PagePieces.of(listOf(page("a", text)), size = 1_000).flatten().first().text.trimEnd().endsWith("a"))
    }

    /** Dot M5-01, M5-02, M5-05. */
    @Test fun theSizesHoldAtTheVeryLetterTheyName() {
        assertEquals(1, PagePieces.of(listOf(page("a", "x".repeat(24_000)))).flatten().size)
        assertEquals(2, PagePieces.of(listOf(page("a", "x".repeat(24_001)))).flatten().size)
        val quote = "Five"
        assertEquals("a".repeat(350) + quote, PagePieces.around("a".repeat(900) + quote, quote))
        assertEquals("aaaaaa ", PagePieces.of(listOf(page("a", "aaaaaa bbbbbbbbb")), size = 10).flatten().first().text)
    }
}
