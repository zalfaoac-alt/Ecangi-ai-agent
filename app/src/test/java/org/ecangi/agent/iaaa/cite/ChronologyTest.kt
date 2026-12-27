package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** C5 Batch 2, AUD-03 (helper level): currentness is judged for the claim, from the quote's dates first, then declared
 * dates. */
class ChronologyTest {
    private fun veto(claim: String, quote: String, page: String = quote, declared: List<Int> = emptyList()) =
        ClaimEvidence.veto(claim, listOf(quote), listOf(page), 2026, declared)

    @Test fun aValidOlderAuthoritativeDocumentIsNotOutdatedByAge() {
        assertNull(veto("The law currently requires a permit for any new floor.",
            "Law 646 of 2004 requires a permit for any new floor."))
    }

    @Test fun aSupersededTextIsFlagged() {
        val page = "The 2015 decree sets the fine at 500,000 pounds. This decree was amended in 2023."
        assertEquals("possibly_superseded", veto("The fine is currently 500,000 pounds.",
            "The 2015 decree sets the fine at 500,000 pounds.", page))
    }

    @Test fun aRecentPageWithAnOldFigureIsOutdated() {
        assertEquals("possibly_outdated", veto("The rate is currently 5.2 percent.",
            "In 2019 the rate was 5.2 percent.", declared = listOf(2026)))
    }

    @Test fun anUndatedFigureIsJudgedByTheDeclaredDateOrUnknown() {
        assertEquals("currentness_unknown", veto("The rate is currently 5.2 percent.",
            "The rate is 5.2 percent, the bank said."))
        assertNull(veto("The rate is currently 5.2 percent.", "The rate is 5.2 percent, the bank said.",
            declared = listOf(2026)))
        assertEquals("possibly_outdated", veto("The rate is currently 5.2 percent.",
            "The rate is 5.2 percent, the bank said.", declared = listOf(2019)))
    }

    @Test fun aCurrentDatedFigureIsCurrent() {
        assertNull(veto("The rate is currently 5.2 percent.", "In 2026 the rate is 5.2 percent."))
        assertNull("no 'now' in the sentence: not a currentness claim",
            veto("The rate was 5.2 percent in 2019.", "In 2019 the rate was 5.2 percent."))
    }
}
