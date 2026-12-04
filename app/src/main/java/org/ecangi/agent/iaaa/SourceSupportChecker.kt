package org.ecangi.agent.iaaa

import java.text.Normalizer
import java.util.Locale

/**
 * Checks whether a LINKED sentence is quoted in one of its cited session sources.
 * The caller supplies source text in memory; this class performs no I/O or persistence.
 */
class SourceSupportChecker {
    data class Result(
        val status: String,
        val reason: String?,
        val sourceId: String?,
        val quote: String?
    )

    /** A normalized match returns the actual source excerpt, not rewritten text. */
    fun checkLiteralQuote(
        sourceId: String,
        quote: String,
        sourceTextsById: Map<String, String>
    ): Result {
        if (quote.isBlank()) return Result("UNSUPPORTED", "missing_quote", null, null)
        if (quote.trimEnd().endsWith(':') || quote.trimEnd().endsWith('：'))
            return Result("UNSUPPORTED", "quote_incomplete", null, null)
        val target = normalize(quote).text
        if (target.length < 20) return Result("UNSUPPORTED", "quote_too_short", null, null)
        val source = sourceTextsById[sourceId]
            ?: return Result("UNSUPPORTED", "unknown_source", null, null)
        val normalized = normalize(source)
        var at = normalized.text.indexOf(target)
        var omittedNegation = false
        while (at >= 0) {
            val end = at + target.length
            if (wholeWords(normalized.text, target, at, end)) {
                val before = normalized.text.substring(maxOf(0, at - 28), at)
                if (NEGATION_BEFORE_QUOTE.containsMatchIn(before)) omittedNegation = true
                else return Result("SUPPORTED", null, sourceId,
                    source.substring(normalized.starts[at], normalized.ends[end - 1]))
            }
            at = normalized.text.indexOf(target, at + 1)
        }
        return Result("UNSUPPORTED", if (omittedNegation) "quote_omits_negation" else "no_matching_quote", null, null)
    }

    /** The same existing normalization applies to claim text and citation. */
    fun textContainsQuote(text: String, quote: String): Boolean {
        val needle = normalize(quote).text
        return needle.isNotEmpty() && normalize(text).text.contains(needle)
    }

    /**
     * Minimal nonnumeric contradiction check: the same wording after removing an explicit negation.
     * This does not equate paraphrases, infer causes, or decide what a different entity did.
     */
    internal fun explicitlyOpposes(claim: String, quotes: List<String>): Boolean {
        val expected = polarity(claim)
        if (expected.first.isBlank()) return false
        val sameWording = quotes.asSequence().flatMap { org.ecangi.agent.iaaa.cite.SentenceSplitter.split(it).asSequence() }
            .map(::polarity).filter { it.first == expected.first }.toList()
        return sameWording.isNotEmpty() && sameWording.none { it.second == expected.second }
    }

    private fun polarity(text: String): Pair<String, Boolean> {
        val normalized = normalize(text.replace('’', '\'')).text
        val negative = POLARITY_WORD.containsMatchIn(normalized)
        val neutral = if (negative) FRENCH_NEGATION.replace(POLARITY_WORD.replace(normalized, " "), "") else normalized
        return WORD_SEPARATOR.replace(neutral, " ").trim() to negative
    }

    private val POLARITY_WORD = Regex(
        "n['’]t(?!\\p{L})|(?<!\\p{L})(?:not(?!\\s+only\\b)|never|no longer|pas(?!\\s+seulement\\b)|jamais|لم|لن|ليس|ليست)(?!\\p{L})"
    )
    private val FRENCH_NEGATION = Regex("(?<!\\p{L})(?:ne\\s+|n')")
    private val WORD_SEPARATOR = Regex("[^\\p{L}\\p{N}]+")
    private val NEGATION_BEFORE_QUOTE =
        Regex("(?:(?<!\\p{L})(?:not|never|pas|jamais|لم|لن|ليس|ليست)|n['’]t)\\s+$")

    private fun wholeWords(source: String, quote: String, at: Int, end: Int): Boolean =
        (!quote.first().isLetterOrDigit() || at == 0 || !source[at - 1].isLetterOrDigit()) &&
            (!quote.last().isLetterOrDigit() || end == source.length || !source[end].isLetterOrDigit())

    private data class Normalized(
        val text: String,
        val starts: List<Int>,
        val ends: List<Int>
    )

    fun check(
        sentence: SentenceSourceLinker.Sentence,
        sourceTextsById: Map<String, String>
    ): Result {
        val unsupported = Result("UNSUPPORTED", "no_matching_quote", null, null)
        if (sentence.status != "LINKED" || sentence.sourceIds.isEmpty()) return unsupported

        val target = normalize(sentence.text).text
        if (target.isEmpty()) return unsupported

        // Never inspect uncited sources, even if they contain an exact quotation.
        for (citedId in sentence.sourceIds) {
            val source = sourceTextsById.entries.firstOrNull {
                it.key.equals(citedId, ignoreCase = true)
            }?.value ?: continue
            if (source.isBlank()) continue

            val normalized = normalize(source)
            var position = normalized.text.indexOf(target)
            while (position >= 0) {
                val after = position + target.length
                // A quote must not be merely a substring inside a longer word.
                if (wholeWords(normalized.text, target, position, after)) {
                    val originalStart = normalized.starts[position]
                    val originalEnd = normalized.ends[after - 1]
                    return Result(
                        "SUPPORTED", null, citedId,
                        source.substring(originalStart, originalEnd)
                    )
                }
                position = normalized.text.indexOf(target, position + 1)
            }
        }
        return unsupported
    }

    /**
     * Normalize text and keep original UTF-16 offsets, so the returned quote is
     * the real source excerpt, not reconstructed or normalized text.
     */
    private fun normalize(value: String): Normalized {
        val text = StringBuilder()
        val starts = mutableListOf<Int>()
        val ends = mutableListOf<Int>()
        var offset = 0

        while (offset < value.length) {
            val originalCodePoint = Character.codePointAt(value, offset)
            val originalEnd = offset + Character.charCount(originalCodePoint)
            val decomposed = Normalizer.normalize(
                String(Character.toChars(originalCodePoint)), Normalizer.Form.NFKD
            ).lowercase(Locale.ROOT)

            var foldedOffset = 0
            while (foldedOffset < decomposed.length) {
                val cp = Character.codePointAt(decomposed, foldedOffset)
                foldedOffset += Character.charCount(cp)

                if (isMark(cp) || cp == 0x0640) {
                    // Include trailing marks in the original quoted substring.
                    if (ends.isNotEmpty()) ends[ends.lastIndex] = originalEnd
                    continue
                }
                if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                    if (text.isNotEmpty()) {
                        if (text.last() == ' ') {
                            ends[ends.lastIndex] = originalEnd
                        } else {
                            text.append(' ')
                            starts.add(offset)
                            ends.add(originalEnd)
                        }
                    }
                    continue
                }

                val digit = Character.digit(cp, 10)
                val normalizedCharacter = when {
                    Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER.toInt() &&
                        digit in 0..9 -> digit.toString()
                    cp == 0x0649 || cp == 0x06CC -> "ي" // Alef maqsura / Persian yeh
                    cp == 0x06A9 -> "ك" // Persian kaf
                    cp == 0x0671 -> "ا" // Alef wasla
                    else -> String(Character.toChars(cp))
                }
                for (character in normalizedCharacter) {
                    text.append(character)
                    starts.add(offset)
                    ends.add(originalEnd)
                }
            }
            offset = originalEnd
        }

        if (text.isNotEmpty() && text.last() == ' ') {
            text.deleteCharAt(text.lastIndex)
            starts.removeAt(starts.lastIndex)
            ends.removeAt(ends.lastIndex)
        }
        return Normalized(text.toString(), starts, ends)
    }

    private fun isMark(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }
}
