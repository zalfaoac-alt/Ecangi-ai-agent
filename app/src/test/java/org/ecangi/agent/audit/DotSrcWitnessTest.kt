package org.ecangi.agent.audit

import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.NumberTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Dot's witnesses on 63accf68 for sources (SRC-R01), with Dot's own values. The first two were red there. */
class DotSrcWitnessTest {
    private fun check(page: String, claim: String, quote: String): CitedAnswerVerifier.Result {
        val sources = mapOf("fixture" to page)
        val literal = SourceSupportChecker()
        val binding = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String): String? {
                val r = literal.checkLiteralQuote(sourceId, quote, sources)
                return if (r.status == "SUPPORTED") null else r.reason ?: "no_matching_quote"
            }
            override fun pageNumbers(sourceId: String) = NumberTokens.extract(sources[sourceId].orEmpty())
            override fun pageText(sourceId: String) = sources[sourceId].orEmpty()
        }
        return CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true, "$claim [1]",
            listOf(CitedAnswerVerifier.Citation(1, "fixture", quote)), binding)
    }

    @Test fun partialNumericTokenCannotSupportDifferentValue() {
        val r = check("The requested funding amount is 10000 dollars.", "The requested funding amount is 1000.",
            "The requested funding amount is 1000")
        assertFalse(r.segments.any { it.status == CitedAnswerVerifier.Status.SUPPORTED })
    }

    @Test fun clippedConditionCannotSupportUnconditionalClaim() {
        val r = check("The requested grant is officially approved only after independent review.",
            "The requested grant is officially approved.", "The requested grant is officially approved")
        assertFalse(r.segments.any { it.status == CitedAnswerVerifier.Status.SUPPORTED })
    }

    @Test fun actualCompleteVerbatimSentenceStillSupports() {
        val page = "The requested grant is officially approved."
        assertEquals(CitedAnswerVerifier.Status.SUPPORTED, check(page, page, page).segments.single().status)
    }
}
