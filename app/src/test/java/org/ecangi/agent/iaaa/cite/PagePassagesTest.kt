package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePassagesTest {
    private val page = "Sales rose to 40 million euros in 2025. Staff numbers stayed at 300 people. The firm opened " +
        "two shops in Lyon.\n\nEuro\n\n96,370.33 LBP\n\nDollar\n\n89,500 LBP"
    private val passages = PagePassages(mapOf("p" to page))

    @Test fun figuresLeadAndWordsDecideBetweenEquals() {
        assertEquals(listOf("Sales rose to 40 million euros in 2025."),
            passages.near("مبيعات 2025 بلغت 40 مليون يورو", "p", emptyList()))
        assertEquals(listOf("The firm opened two shops in Lyon."),
            passages.near("It opened two shops in Lyon", "p", emptyList()))
    }

    @Test fun aSentenceWithTwoFiguresMayNeedTwoPassages() =
        assertEquals(listOf("Sales rose to 40 million euros in 2025.", "Staff numbers stayed at 300 people."),
            PagePassages(mapOf("p" to
            "Sales rose to 40 million euros in 2025.\n" + "The weather was mild and nothing else happened.\n".repeat(
                30) + "Staff numbers stayed at 300 people."))
            .near("40 million with 300 people", "p", emptyList()))

    @Test fun aTableCellKeepsItsLabel() = assertTrue(passages.near("اليورو يساوي 96,370.33 ليرة", "p", emptyList())
        .single().contains("Euro"))

    @Test fun whenNothingIsNearTheWritersOwnQuoteIsKeptAndElseNothing() {
        assertEquals(emptyList<String>(), passages.near("كلام لا علاقة له", "p", emptyList()))
        assertEquals(listOf("Staff numbers stayed at 300 people."),
            passages.near("كلام لا علاقة له", "p", listOf("Staff numbers stayed at 300 people.")))
    }

    /** Dot M4-11, M4-13. */
    @Test fun amongPassagesWithTheSameFigureTheNearestWordsWinAndAShortSentenceIsFoundToo() {
        val p = PagePassages(mapOf(
            "p" to "The port handled 40 ships.\nThe old hotel rents 40 rooms.\nThe market counts 40 stalls."))
        assertEquals(listOf("The old hotel rents 40 rooms."), p.near("The hotel has 40 rooms", "p", emptyList()))
        assertEquals(listOf("The firm opened two shops in Lyon."),
            passages.near("Lyon shops inaugurated", "p", emptyList()))
    }

    /** Dot M4-17: a figure keeps its row and the headings just above it. */
    @Test fun aCellKeepsTheLabelsThatStandAboveIt() {
        val near = PagePassages.adjacent("Exchange rates\n\nCentral bank\n\nEuro\n\n96,370.33 LBP", setOf("96370.33"))
            .toList()
        assertTrue(near.toString(), near.any { it.startsWith("Exchange rates") })
    }

    private fun near(claim: String, text: String) = PagePassages(mapOf("p" to text)).near(claim, "p", emptyList())

    /** Dot M4-08, M4-09, M4-10: the limits hold at the very letter they name. */
    @Test fun aPassageAtTheLimitStillCounts() {
        val short = "The hotel is closed."
        assertEquals(20 to listOf(short), short.length to near("hotel closed", short))
        val long = "Cedar " + "hotel ".repeat(198) + "owns."
        assertEquals(1_199 to listOf(long), long.length to near("cedar hotel owns", long))
        val longest = long.dropLast(1) + "s."
        assertEquals(1_200 to listOf(longest), longest.length to near("cedar hotel ownss", longest))
        val cell = "Euro\n\n96,370.33 LBP"
        val table = "words only.\n".repeat(9_000).take(100_000 - cell.length - 2) + "\n\n" + cell
        assertEquals(100_000, table.length)
        assertTrue(near("Euro 96,370.33", table + "\n\nAfter").single().endsWith("LBP"))
    }

    /** Dot M4-15, M4-16. */
    @Test fun aTableReachesAsFarAsItSays() {
        val rows = "Rate 11 here\n" + "word\n".repeat(14) + "Rate 22 there"
        assertEquals(listOf(rows), PagePassages.adjacent(rows, setOf("11", "22")).toList())
        fun wide(n: Int) = "Rate 11 " + "x".repeat(n - 8 - 1 - 13) + "\nRate 22 there"
        assertEquals(700, wide(700).length)
        assertEquals(1, PagePassages.adjacent(wide(700), setOf("11", "22")).count())
        assertEquals(0, PagePassages.adjacent(wide(701), setOf("11", "22")).count())
    }
}
