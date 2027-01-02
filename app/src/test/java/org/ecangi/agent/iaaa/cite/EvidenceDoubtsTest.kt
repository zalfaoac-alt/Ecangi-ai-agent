package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.ecangi.agent.iaaa.cite.SemanticSupport.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceDoubtsTest {
    private val year = 2026
    private fun of(claim: String, quote: String) =
        EvidenceDoubts.of(claim, NumberTokens.extract(claim), listOf(quote), listOf(quote),
            EvidenceDoubts.Years(year, emptyList()))

    private fun judged(claim: String, quote: String, verdict: Verdict?) = CitedAnswerVerifier.verify(
        CitedAnswerVerifier.Mode.RESEARCH,
        true, claim, listOf(CitedAnswerVerifier.Citation(1, "s", quote)),
        CitedAnswerVerifier.QuoteCheck { _, _ -> null }.withAssessment(verdict), currentYear = year).segments.single()

    @Test fun aWordIsADoubtAndAFigureIsNot() {
        val condition = of("Residents may import one car",
            "Residents may import one car if they lived abroad for two years.")!!
        assertEquals("condition_in_source" to true, condition.reason to condition.wording)
        val magnitude = of("Sales reached 5 billion euros", "Sales reached 5 million euros.")!!
        assertEquals("magnitude_mismatch" to false, magnitude.reason to magnitude.wording)
        assertNull(of("Sales reached 5 million euros", "Sales reached 5 million euros."))
    }

    @Test fun whoeverReadBothSettlesTheDoubt() {
        val claim = "Residents may import one car [1]."
        val quote = "Residents may import one car if they wish."
        assertEquals("condition_in_source", judged(claim, quote, null).reason)
        assertEquals(Status.SUPPORTED, judged(claim, quote, Verdict.SUPPORTED).status)
        assertEquals("contradicted_by_source", judged(claim, quote, Verdict.CONTRADICTED).reason)
    }

    @Test fun noVerdictExcusesAWrongFigure() {
        val s = judged("Sales reached 5 billion euros [1].", "Sales reached 5 million euros.", Verdict.SUPPORTED)
        assertEquals(Status.UNVERIFIED to "magnitude_mismatch", s.status to s.reason)
        assertEquals("number_not_in_quote", judged("Sales reached 7 euros [1].", "Sales reached 5 euros.",
            Verdict.SUPPORTED).reason)
    }

    @Test fun itsOwnForecastIsNamedAndNotCalledUnverified() {
        val cited = judged("I expect rents near 900 dollars next year [1].", "Rents rose to 850 dollars.",
            Verdict.INFERENCE)
        assertEquals(Status.INFERRED to null, cited.status to cited.reason)
        val uncited = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "My estimate is 900 dollars.", emptyList(),
            CitedAnswerVerifier.QuoteCheck { _, _ -> null }.withAssessment(Verdict.INFERENCE))
        assertEquals(Status.INFERRED, uncited.segments.single().status)
        assertEquals("not a fact to be proved", 0, uncited.factualCount)
        assertTrue(AnswerAnnotator.annotate(uncited).contains(MarkdownLite.FLAG_INFERRED))
        assertEquals("My estimate is 900 dollars.", AnswerAnnotator.labelled(uncited))
        assertTrue(CitedExport.build(uncited, emptyMap()).contains("[the answer's own conclusion]"))
        assertEquals(uncited.segments, VerificationCodec.decode(VerificationCodec.encode(uncited))!!.segments)
        assertNull(org.ecangi.agent.iaaa.RevisionRound.request(uncited))
    }

    @Test fun theDoubtReachesTheReaderAndEveryWordingReasonHasOne() {
        val item = SemanticJudge.Item("a", listOf("b"), EvidenceDoubts.hint("condition_in_source"))
        assertTrue(SemanticJudge.prompt(listOf(item)).contains("DOUBT: the quote may set a condition"))
        assertNull(EvidenceDoubts.hint("unit_mismatch"))
        assertEquals(mapOf(item to Verdict.INFERENCE), SemanticJudge.parse("""{"items":[{"i":1,"verdict":"inference"}]}""", listOf(item)))
    }
}
