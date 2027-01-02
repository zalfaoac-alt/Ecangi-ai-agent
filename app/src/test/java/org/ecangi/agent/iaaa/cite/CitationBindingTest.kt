package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CitationBindingTest {
    private val pages = mapOf("a" to "Rent rose to 850 dollars in May.", "b" to "Taxes fell to 5 percent in June.")
    private val check = object : CitedAnswerVerifier.QuoteCheck {
        override fun reasonOrNull(sourceId: String, quote: String) = if (
            pages[sourceId].orEmpty().contains(quote)) null else "no_matching_quote"
        override fun sourceFor(quote: String) = pages.keys.firstOrNull { reasonOrNull(it, quote) == null }
    }

    @Test fun aWrongPageIsSetRightByTheQuoteAndAnInventedQuoteIsRejected() {
        val bound = CitationBinding.bind(listOf(Citation(1, "b", "Rent rose to 850 dollars in May."),
            Citation(2, "a", "Invented words here.")), check)
        assertEquals("a", bound.valid.getValue(1).sourceId)
        assertEquals(mapOf(2 to "no_matching_quote"), bound.failures)
        assertTrue(2 in bound.rejected)
    }

    @Test fun twoPagesUnderOneNumberKeepTheirOwnQuotes() {
        val bound = CitationBinding.bind(listOf(Citation(1, "a", "Rent rose to 850 dollars in May."),
            Citation(1, "b", "Taxes fell to 5 percent in June.")), check)
        assertEquals(listOf("a", "b"), bound.bound.getValue(1).map { it.sourceId })
        assertEquals("Rent rose to 850 dollars in May.", bound.valid.getValue(1).quote)
    }
}
