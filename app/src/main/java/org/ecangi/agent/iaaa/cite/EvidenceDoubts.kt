package org.ecangi.agent.iaaa.cite

/**
 * What the code notices between a sentence and its quotes before anything is called supported. A figure, a unit, what
 * it measures, a date or a name that does not match is decided here. A matter of wording (a negation, "may", "if",
 * "about", a rise against a fall) is only a doubt: lists of words cannot read a sentence, so the doubt is handed to the
 * assessment, which reads both. Without an assessment the doubt stands.
 */
internal object EvidenceDoubts {
    data class Doubt(val reason: String, val wording: Boolean)

    private val WORDING = mapOf(
        "quote_polarity_conflict" to "one of the two may be a denial of the other",
        "translation_polarity_conflict" to "one of the two may carry a negation the other does not",
        "contradicted_by_source" to "one may say a rise, an opening, a win or an approval where the other says the reverse",
        "allegation_in_source" to "the quote may only report an allegation or a rumour",
        "uncertain_in_source" to "the quote may only say that it could be so",
        "condition_in_source" to "the quote may set a condition the sentence leaves out",
        "estimate_in_source" to "the quote may give an estimate or a bound, not an exact figure",
        "range_in_source" to "the quote may give a range, not one figure",
        "possibly_superseded" to "the page may say that this text was later changed or repealed"
    )

    fun isWording(reason: String?): Boolean = reason in WORDING

    /** What the assessment is asked to look at, or null when nothing was noticed. */
    fun hint(reason: String?): String? = WORDING[reason]

    /** The year it is now, and the years the pages say of themselves. */
    class Years(val current: Int, val declared: List<Int>)

    fun of(claim: String, numbers: Set<String>, quotes: List<String>, pages: List<String>, years: Years): Doubt? {
        val reason = when {
            QuotePolarity.conflicts(claim, quotes) -> "quote_polarity_conflict"
            QuoteFinancialMetric.conflicts(claim, numbers, quotes) -> "quote_financial_metric_conflict"
            else -> ClaimEvidence.veto(claim, quotes, pages, years.current, years.declared)
        } ?: return null
        return Doubt(reason, isWording(reason))
    }
}
