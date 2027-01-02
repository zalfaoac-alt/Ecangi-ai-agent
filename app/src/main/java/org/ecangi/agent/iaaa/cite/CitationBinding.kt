package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.QuoteCheck

/** Binds each number of an answer to the quotes that really stand in the pages read, each quote to its own page. */
internal object CitationBinding {
    data class Bound(
        val valid: Map<Int, Citation>, val failures: Map<Int, String>,
        val rejected: Map<Int, Citation>, val bound: Map<Int, List<Citation>>
    )

    private fun resolveCitation(c: Citation, quoteCheck: QuoteCheck): Pair<Citation?, String?> {
        val id = c.sourceId?.trim().orEmpty()
        val quote = c.quote?.trim().orEmpty()
        val expanded = quoteCheck.expand(id, quote)
        val reason = citationReason(c.n, id, quote, expanded, quoteCheck)
        val resolved = if (reason == null || c.n !in 1..FreeAnswer.MOST || quote.isEmpty()) null
            else quoteCheck.sourceFor(quote)?.takeIf { quoteCheck.reasonOrNull(it, quoteCheck.expand(
                it, quote)) == null }
        val source = if (reason == null) id else resolved
        val q = source?.let { wholeQuote(quoteCheck, it, if (it == id) expanded else quoteCheck.expand(it, quote)) }
        return if (source != null && q != null) c.copy(sourceId = source, quote = if (q == quote) c.quote else
            q) to null
        else null to if (source != null) "quote_incomplete" else reason
    }

    fun bind(citations: List<Citation>, quoteCheck: QuoteCheck): Bound {
        val valid = linkedMapOf<Int, Citation>()
        val failures = linkedMapOf<Int, String>()
        val rejected = linkedMapOf<Int, Citation>()
        val bound = linkedMapOf<Int, List<Citation>>()
        for ((n, group) in citations.groupBy { it.n }) {
            val accepted = mutableListOf<Citation>()
            var firstReason: String? = null
            for (c in group) {
                val (citation, reason) = resolveCitation(c, quoteCheck)
                if (citation != null) accepted.add(citation) else if (firstReason == null) firstReason = reason
            }
            if (accepted.isNotEmpty()) {
                // C5.1: one source per marker entry; quotes of another source are never attributed to the first one.
                val first = accepted.first().sourceId
                valid[n] = accepted.first().copy(quote = accepted.filter { it.sourceId == first }.joinToString(" … ") {
                    it.quote.orEmpty() })
                bound[n] = accepted.toList()
            } else {
                failures[n] = requireNotNull(firstReason)
                rejected[n] = group.first()
            }
        }
        return Bound(valid, failures, rejected, bound)
    }
}

// SRC-R01: judged and shown with the whole sentence it was cut from, as the page has it.
private fun wholeQuote(quoteCheck: QuoteCheck, source: String, q: String): String? {
    val page = quoteCheck.pageText(source)
    if (page.isEmpty()) return q // legacy quote-check providers expose only the quote
    return SourceSupportChecker().sentenceContext(page, q)?.takeIf { it.complete }?.text
}

private fun citationReason(number: Int, id: String, quote: String, expanded: String, check: QuoteCheck): String? =
    when {
        number !in 1..FreeAnswer.MOST -> "bad_citation_number"
        quote.isEmpty() -> "missing_quote"
        id.isEmpty() -> "missing_source_id"
        else -> check.reasonOrNull(id, expanded)
    }
