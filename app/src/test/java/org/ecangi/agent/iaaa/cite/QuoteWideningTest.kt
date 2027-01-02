package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteWideningTest {
    private val page = "Population history\n\nYear\n\nPopulation\n\n2024\n\n5,805,962\n\n2025\n\n5,849,420\n\nEnd " +
        "of table."

    @Test fun tableCellIsWidenedToNeighbouringLines() {
        val widened = QuoteWidening.widen(page, "2025\n\n5,849,420") { page.contains(it) }!!
        assertTrue(widened.contains("2025"))
        assertTrue(widened.contains("5,849,420"))
        assertTrue(widened.replace(Regex("\\s+"), " ").length >= 20)
        assertTrue(page.contains(widened))
    }

    @Test fun whitespaceDifferencesStillMatch() {
        assertNotNull(QuoteWidening.widen(page, "2025 5,849,420") { page.contains(it) })
    }

    @Test fun absentQuoteIsNotWidened() {
        assertNull(QuoteWidening.widen(page, "2026 6,000,000") { true })
    }

    @Test fun rejectedCandidatesAreNotReturned() {
        assertNull(QuoteWidening.widen(page, "2025\n\n5,849,420") { false })
    }
}
