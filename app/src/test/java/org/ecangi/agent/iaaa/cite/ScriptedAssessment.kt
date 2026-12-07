package org.ecangi.agent.iaaa.cite

/**
 * Test support (C5 Batch 2): stands in for SemanticJudge's verdict, so the tests of the citation and number layers can
 * state "an assessment found that the quotes state this sentence" explicitly. It never decides a number, a quote or a
 * veto; those still run as in production. Production verdicts come only from SemanticJudge.
 */
internal fun CitedAnswerVerifier.QuoteCheck.withAssessment(
    verdict: SemanticSupport.Verdict? = SemanticSupport.Verdict.SUPPORTED
): CitedAnswerVerifier.QuoteCheck {
    val base = this
    return object : CitedAnswerVerifier.QuoteCheck {
        override fun reasonOrNull(sourceId: String, quote: String) = base.reasonOrNull(sourceId, quote)
        override fun sourceFor(quote: String) = base.sourceFor(quote)
        override fun expand(sourceId: String, quote: String) = base.expand(sourceId, quote)
        override fun pageNumbers(sourceId: String) = base.pageNumbers(sourceId)
        override fun pageText(sourceId: String) = base.pageText(sourceId)
        override fun declaredYears(sourceId: String) = base.declaredYears(sourceId)
        override fun assessment(claim: String, quotes: List<String>) = verdict
    }
}
