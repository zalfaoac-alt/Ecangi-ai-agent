package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePassagesTest {
    private val page = "Sales rose to 40 million euros in 2025. Staff numbers stayed at 300 people. The firm opened two shops in Lyon.\n\nEuro\n\n96,370.33 LBP\n\nDollar\n\n89,500 LBP"
    private val passages = PagePassages(mapOf("p" to page))

    @Test fun figuresLeadAndWordsDecideBetweenEquals() {
        assertEquals(listOf("Sales rose to 40 million euros in 2025."), passages.near("مبيعات 2025 بلغت 40 مليون يورو", "p", emptyList()))
        assertEquals(listOf("The firm opened two shops in Lyon."), passages.near("It opened two shops in Lyon", "p", emptyList()))
    }

    @Test fun aSentenceWithTwoFiguresMayNeedTwoPassages() =
        assertEquals(listOf("Sales rose to 40 million euros in 2025.", "Staff numbers stayed at 300 people."), PagePassages(mapOf("p" to
            "Sales rose to 40 million euros in 2025.\n" + "The weather was mild and nothing else happened.\n".repeat(30) + "Staff numbers stayed at 300 people."))
            .near("40 million with 300 people", "p", emptyList()))

    @Test fun aTableCellKeepsItsLabel() = assertTrue(passages.near("اليورو يساوي 96,370.33 ليرة", "p", emptyList()).single().contains("Euro"))

    @Test fun whenNothingIsNearTheWritersOwnQuoteIsKeptAndElseNothing() {
        assertEquals(emptyList<String>(), passages.near("كلام لا علاقة له", "p", emptyList()))
        assertEquals(listOf("Staff numbers stayed at 300 people."), passages.near("كلام لا علاقة له", "p", listOf("Staff numbers stayed at 300 people.")))
    }

    /** Dot M4-11, M4-13. */
    @Test fun amongPassagesWithTheSameFigureTheNearestWordsWinAndAShortSentenceIsFoundToo() {
        val p = PagePassages(mapOf("p" to "The port handled 40 ships.\nThe old hotel rents 40 rooms.\nThe market counts 40 stalls."))
        assertEquals(listOf("The old hotel rents 40 rooms."), p.near("The hotel has 40 rooms", "p", emptyList()))
        assertEquals(listOf("The firm opened two shops in Lyon."), passages.near("Lyon shops inaugurated", "p", emptyList()))
    }

    /** Dot M4-17: a figure keeps its row and the headings just above it. */
    @Test fun aCellKeepsTheLabelsThatStandAboveIt() {
        val near = PagePassages.adjacent("Exchange rates\n\nCentral bank\n\nEuro\n\n96,370.33 LBP", setOf("96370.33")).toList()
        assertTrue(near.toString(), near.any { it.startsWith("Exchange rates") })
    }
}
