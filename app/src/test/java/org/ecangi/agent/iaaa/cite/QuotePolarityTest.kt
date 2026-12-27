package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotePolarityTest {
    @Test fun comparesEachCitedClauseRatherThanBorrowingWordsAcrossQuotes() {
        assertTrue(QuotePolarity.conflicts("The coastal trail is open [1]", listOf(
            "The inland trail is open. The coastal trail is not open."
        )))
        assertFalse(QuotePolarity.conflicts("The coastal trail is open [1]", listOf("The inland trail is not open.")))
    }

    @Test fun decliningToInferDoesNotVetoPositiveOrQualifiedMatches() {
        assertFalse(QuotePolarity.conflicts("The coastal trail is open", listOf("The coastal trail is open.")))
        assertFalse(QuotePolarity.conflicts("The coastal trail is open", listOf("The coastal trail is not only open.")))
        assertFalse(QuotePolarity.conflicts("The coastal trail is open",
            listOf("The coastal trail is not necessarily open.")))
    }

    @Test fun documentedScopeIncludesStraightforwardArabicNegation() {
        assertTrue(QuotePolarity.conflicts("هيدا الطريق الجبلي مش مفتوح", listOf("هيدا الطريق الجبلي مفتوح.")))
        assertFalse(QuotePolarity.conflicts("الطريق الجبلي مفتوح", listOf("الجسر القديم لا يزال مغلقا.")))
    }
}
