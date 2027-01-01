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
}
