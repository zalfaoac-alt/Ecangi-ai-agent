package org.ecangi.agent.iaaa.promises

import java.text.Normalizer
import java.time.Instant

/** A review-only backstop for ambiguous forms. It never claims to understand their intent. */
internal object PromiseOfferSurface {
    private const val MIXED_WORD_LIMIT = 2
    private const val MIN_LATIN_LETTERS = 2
    private val diacritics = Regex("""\p{M}+""")
    private val initialInversion = Regex("""^[\p{sc=Latin}&&\p{L}]{4,}[-‐‑][\p{sc=Latin}&&\p{L}]{2,4}\s""")
    private val shortArabicAddress = Regex("""^[\p{sc=Arabic}&&\p{L}]{1,3}ك[من]?\s""")
    private val asciiAlphanumeric = Regex("[A-Za-z0-9]+")

    fun needsReview(evidence: String, sentAt: Instant?): Boolean {
        val normalized = diacritics.replace(Normalizer.normalize(evidence, Normalizer.Form.NFKC), "")
        return resemblesUnmarkedRequest(normalized) || isUnanchoredMixedOrthography(normalized, evidence, sentAt)
    }

    private fun resemblesUnmarkedRequest(text: String): Boolean =
        text.lastOrNull()?.isLetterOrDigit() == true &&
            (initialInversion.containsMatchIn(text) || shortArabicAddress.containsMatchIn(text))

    // One mixed token may be an identifier. Multiple lowercase letter/digit forms may instead be phonetic spelling.
    // An independently grounded calendar anchor clears this particular review cue, never any request cue.
    private fun isUnanchoredMixedOrthography(text: String, evidence: String, sentAt: Instant?): Boolean {
        val mixed = asciiAlphanumeric.findAll(text).map { it.value }.filter(::isMixedWord).take(MIXED_WORD_LIMIT)
        return mixed.count() == MIXED_WORD_LIMIT && PromiseDueDate.resolve(evidence, sentAt) == null
    }

    private fun isMixedWord(word: String): Boolean =
        word.any { it in 'a'..'z' } && word.any { it in '0'..'9' } && word.count(Char::isLetter) >= MIN_LATIN_LETTERS
}
