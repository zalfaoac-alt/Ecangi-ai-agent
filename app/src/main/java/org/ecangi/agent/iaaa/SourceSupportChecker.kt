package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cite.SourceSentence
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

    /**
     * A normalized match returns the actual source excerpt, not rewritten text. The excerpt is whole words and whole
     * numbers: "1000" is not a quote of "10000", of "1000.5" or of "-1000" ("quote_cut").
     */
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
        val at = wholeMatch(normalized.text, target)
        if (at < 0) return Result("UNSUPPORTED", if (target in normalized.text) "quote_cut" else "no_matching_quote", null, null)
        val original = source.substring(normalized.starts[at], normalized.ends[at + target.length - 1])
        return Result("SUPPORTED", null, sourceId, original)
    }

    /** The whole sentences of the source that [quote] was taken from; null when it is not there as a whole quote. */
    internal fun sentencesOf(source: String, quote: String): String? = sentenceContext(source, quote)?.text

    internal fun sentenceContext(source: String, quote: String): SourceSentence.Context? {
        val target = normalize(quote).text.ifEmpty { return null }
        val normalized = normalize(source)
        val at = wholeMatch(normalized.text, target)
        return if (at < 0) null
            else SourceSentence.around(source, normalized.starts[at], normalized.ends[at + target.length - 1])
    }

    /** Where [target] stands in [text] without cutting a word or a number, or -1. */
    private fun wholeMatch(text: String, target: String): Int {
        var at = text.indexOf(target)
        while (at >= 0 && cut(text, at, at + target.length)) at = text.indexOf(target, at + 1)
        return at
    }

    private fun cut(text: String, start: Int, end: Int): Boolean {
        val before = text.getOrNull(start - 1); val after = text.getOrNull(end)
        fun joins(c: Char?) = c?.isLetterOrDigit() == true
        val cutBefore = text[start].isLetterOrDigit() && joins(before)
        val cutAfter = text[end - 1].isLetterOrDigit() && joins(after)
        if (cutBefore || cutAfter) return true
        // Use the same grouping form as NumberTokens, after Unicode whitespace/digit normalization.
        if (SPACE_GROUPED.findAll(text).any { m -> start in (m.range.first + 1)..m.range.last ||
                    end in (m.range.first + 1)..m.range.last }) return true
        fun digit(at: Int) = text.getOrNull(at)?.isDigit() == true
        // A decimal or thousands part left out, on either side, or a sign.
        return digit(end - 1) && after in SEPARATORS && digit(end + 1) ||
            digit(start) && (before in SEPARATORS && digit(start - 2) || before in SIGNS && !joins(text.getOrNull(start - 2)))
    }

    /** The same existing normalization applies to claim text and citation. */
    fun textContainsQuote(text: String, quote: String): Boolean {
        val needle = normalize(quote).text
        return needle.isNotEmpty() && normalize(text).text.contains(needle)
    }

    private companion object {
        val SPACE_GROUPED = Regex("(?<![\\d.,])\\d{1,3}(?: \\d{3})+(?!\\d)")
        val SEPARATORS = setOf('.', ',', '\u066B', '\u066C')
        val SIGNS = setOf('-', '\u2212')
    }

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
                val leftOk = !target.first().isLetterOrDigit() ||
                    position == 0 || !normalized.text[position - 1].isLetterOrDigit()
                val rightOk = !target.last().isLetterOrDigit() ||
                    after == normalized.text.length ||
                    !normalized.text[after].isLetterOrDigit()
                if (leftOk && rightOk) {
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
