package org.ecangi.agent.iaaa.cite

import java.text.Normalizer
import java.util.Locale

/** Narrow veto: a shared number does not make revenues and profits interchangeable. */
internal object QuoteFinancialMetric {
    private enum class Measure { REVENUE, PROFIT }
    private val dateQualifier = Regex("""(?<!\p{L})(?:in|en|عام|سنة|في)\s+([12][0-9]{3})(?![\p{L}\p{N}])""")
    private val marks = Regex("[\\p{M}ـ]")
    private val revenue = Regex("""(?<!\p{L})(?:revenues?|chiffre\s+d['’]affaires|و?(?:ال)?ايرادات?(?:ها|ه)?)(?!\p{L})""")
    private val profit = Regex("""(?<!\p{L})(?:profits?|net\s+income|benefices?|و?(?:ال)?ارباح(?:ها|ه)?)(?!\p{L})""")

    private fun measures(text: String): Set<Measure> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKD)
            .lowercase(Locale.ROOT).replace(marks, "")
        return buildSet {
            if (revenue.containsMatchIn(normalized)) add(Measure.REVENUE)
            if (profit.containsMatchIn(normalized)) add(Measure.PROFIT)
        }
    }

    fun conflicts(claim: String, numbers: Set<String>, quotes: List<String>): Boolean {
        val expected = measures(claim).singleOrNull() ?: return false
        val years = dateQualifier.findAll(NumberTokens.normalizeDigits(claim).lowercase(Locale.ROOT))
            .map { it.groupValues[1] }.filter(NumberMatch::isYearToken).toSet()
        val amounts = numbers - years
        if (amounts.isEmpty()) return false
        val matching = quotes.asSequence().flatMap { it.split(" … ").asSequence() }
            .flatMap { SentenceSplitter.split(it).asSequence() }
            .map { clause ->
                val figures = NumberTokens.extract(clause)
                measures(clause) to amounts.filterTo(mutableSetOf()) {
                    when (NumberMatch.match(it, claim, figures, 2)) {
                        NumberMatch.Kind.EXACT, NumberMatch.Kind.ROUNDED -> true
                        else -> false
                    }
                }
            }.filter { it.second.isNotEmpty() }.toList()
        val clean = matching.filter { it.first == setOf(expected) }.flatMap { it.second }.toSet()
        // Do not use a separate unnumbered clause, or one mentioning both measures, to
        // turn a number associated with the other measure into support.
        return matching.any { (labels, matched) ->
            labels.any { it != expected } && matched.any { it !in clean }
        }
    }
}
