package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CitedExportTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val quote = "As of 2025, Greater Beirut has a population of 2.4 million."
    // C5 Batch 2: this test is about export/annotation; the semantic assessment is stated explicitly (scripted).
    private val check = CitedAnswerVerifier.QuoteCheck { _, q ->
        if (q == quote) null else "no_matching_quote" }.withAssessment()

    @Test fun exportListsStatusesAndLedgerUrlsOnly() {
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "Greater Beirut has 2.4 million people [1]. It has 9 districts.",
            listOf(CitedAnswerVerifier.Citation(1, id, quote)), check)
        assertEquals(
            "Type: research (1 of 2 factual statements source-backed)\n\n" +
                "Greater Beirut has 2.4 million people. [1] [supported]\n" +
                "It has 9 districts. [not verified: uncited_number]\n\n" +
                "Sources:\n[1] \"$quote\" - https://en.wikipedia.org/wiki/Beirut",
            CitedExport.build(r, mapOf(id to "https://en.wikipedia.org/wiki/Beirut")))
    }

    @Test fun rejectedCitationsAreListedWithReasonAndRawValues() {
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true, "Beirut has 2.4 million [1].",
            listOf(CitedAnswerVerifier.Citation(1, null, "Beirut has 2.4 million.")), check)
        assertEquals("Type: research (0 of 1 factual statements source-backed)\n\n" +
            "Beirut has 2.4 million. [1] [not verified: missing_source_id]\n\n" +
            "Rejected citations:\n[1] missing_source_id | sourceId: (none) | quote: \"Beirut has 2.4 million.\"",
            CitedExport.build(r, emptyMap()))
    }

    @Test fun chatExportHasNoSourcesSection() {
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.CHAT, false, "Hello!", emptyList(), check)
        assertEquals("Type: general answer (no sources)\n\nHello!", CitedExport.build(r, emptyMap()))
    }

    // D2 (Batch 3): a marker backed by two sources lists both, each with its own quote and address.
    @Test fun everyBoundSourceOfAMarkerIsListed() {
        val a = CitedAnswerVerifier.Citation(1, "s1", "First page quote.")
        val b = CitedAnswerVerifier.Citation(1, "s2", "Second page quote.")
        val result = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.RESEARCH, emptyList(), mapOf(1 to a),
            emptyMap(),
            "", emptyMap(), mapOf(1 to listOf(a, b)))
        val out = CitedExport.build(result, mapOf("s1" to "https://one.example/a", "s2" to "https://two.example/b"))
        assertTrue(out.contains("[1] \"First page quote.\" - https://one.example/a"))
        assertTrue(out.contains("[1] \"Second page quote.\" - https://two.example/b"))
    }
}

