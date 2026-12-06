package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class CitedExportTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val quote = "As of 2025, Greater Beirut has a population of 2.4 million."
    private val check = object : CitedAnswerVerifier.QuoteCheck {
        override fun reasonOrNull(sourceId: String, quote: String) =
            if (sourceId == id && quote == this@CitedExportTest.quote) null else "no_matching_quote"
        override fun provesVerbatimStatement(sourceId: String, originalQuote: String, assertion: String) =
            sourceId == id && VerbatimPassageProof.matches(VerbatimPassageProof.blocks(quote), originalQuote, assertion)
    }

    @Test fun exportListsStatusesAndLedgerUrlsOnly() {
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "$quote [1] It has 9 districts.",
            listOf(CitedAnswerVerifier.Citation(1, id, quote)), check)
        assertEquals(
            "Type: research (1 of 2 checked statements matching source text verbatim)\n\n" +
                "$quote [1] [source text matched]\n" +
                "It has 9 districts. [not verified: uncited_number]\n\n" +
                "Sources:\n[1] \"$quote\" - https://en.wikipedia.org/wiki/Beirut",
            CitedExport.build(r, mapOf(id to "https://en.wikipedia.org/wiki/Beirut")))
    }

    @Test fun rejectedCitationsAreListedWithReasonAndRawValues() {
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true, "Beirut has 2.4 million [1].",
            listOf(CitedAnswerVerifier.Citation(1, null, "Beirut has 2.4 million.")), check)
        assertEquals("Type: research (0 of 1 checked statements matching source text verbatim)\n\n" +
            "Beirut has 2.4 million. [1] [not verified: missing_source_id]\n\n" +
            "Rejected citations:\n[1] missing_source_id | sourceId: (none) | quote: \"Beirut has 2.4 million.\"",
            CitedExport.build(r, emptyMap()))
    }

    @Test fun chatExportHasNoSourcesSection() {
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.CHAT, false, "Hello!", emptyList(), check)
        assertEquals("Type: general answer (no sources)\n\nHello!", CitedExport.build(r, emptyMap()))
    }
}
