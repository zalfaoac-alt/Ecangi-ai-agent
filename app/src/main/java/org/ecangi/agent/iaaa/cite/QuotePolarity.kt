package org.ecangi.agent.iaaa.cite

import java.text.Normalizer
import java.util.Locale

/** Narrow contradiction veto, not a paraphrase, translation or general entailment checker. */
internal object QuotePolarity {
    private val enAux = "(?:am|is|are|was|were|do|does|did|has|have|had|can|could|will|would|should|must)"
    private val englishContraction = Regex("""\b($enAux)n['’]t\b""")
    private val frenchContraction = Regex("""\bn['’](?=\p{L})""")
    private val englishNegation = Regex("""\b($enAux)\s+not\b(?!\s+(?:only|necessarily|merely|just)\b)""")
    private val frenchNegation = Regex("""\bne\s+(\p{L}+)\s+pas\b""")
    private val arabicNegation = Regex("""(?<!\p{L})(?:لا|لم|لن|ليس|ليست|مش)\s+(?!فقط\b)(?=\p{L})""")
    private val arabicMarks = Regex("[\u064B-\u065F\u0670\u0640]")
    private val token = Regex("""[\p{L}\p{M}]+|\p{Nd}+(?:[.,]\p{Nd}+)*""")
    private data class Clause(val terms: List<String>, val negative: Boolean)

    private fun clause(input: String): Clause? {
        val text = Normalizer.normalize(CitedAnswerVerifier.stripMarkers(input), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).replace(arabicMarks, "")
            .replace(englishContraction, "$1 not").replace(Regex("""\bcannot\b"""), "can not")
            .replace(frenchContraction, "ne ")
        val patterns = listOf(englishNegation, frenchNegation, arabicNegation)
        val count = patterns.sumOf { it.findAll(text).count() }
        if (count > 1) return null // scope of a compound or double negation is not known
        val erased = if (count == 0) text else arabicNegation.replace(
            frenchNegation.replace(englishNegation.replace(text, "$1"), "$1"), "")
        val terms = token.findAll(NumberTokens.stripListPrefix(erased)).map { it.value }.toList()
        return if (terms.count { it.any(Char::isLetter) } >= 3) Clause(terms, count == 1) else null
    }

    /** A cited clause that repeats the same words with opposite explicit negation cannot prove the claim. */
    fun conflicts(claim: String, quotes: List<String>): Boolean {
        val asserted = clause(claim) ?: return false
        return quotes.asSequence().flatMap { it.split(" … ").asSequence() }
            .flatMap { SentenceSplitter.split(it).asSequence() }.mapNotNull(::clause)
            .any { it.terms == asserted.terms && it.negative != asserted.negative }
    }
}
