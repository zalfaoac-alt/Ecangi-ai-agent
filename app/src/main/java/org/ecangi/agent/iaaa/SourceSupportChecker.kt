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

    private val RELATION = mapOf(
        "recorded" to "record", "reported" to "report", "received" to "receive",
        "sold" to "sell", "opened" to "open", "closed" to "close",
        "a enregistre" to "record", "a signale" to "report", "a recu" to "receive",
        "a vendu" to "sell", "a ouvert" to "open", "a ferme" to "close",
        "سجل" to "record", "افاد" to "report", "استقبل" to "receive", "باع" to "sell",
        "فتح" to "open", "اغلق" to "close"
    )
    private val LATIN_FRAME = Regex(
        "(?<![\\p{L}\\p{N}])(?:[Tt]he\\s+|[Ll]e\\s+|[Ll]a\\s+)?" +
            "([\\p{Lu}][\\p{L}\\p{M}\\p{N}'’.-]*(?:\\s+[\\p{Lu}][\\p{L}\\p{M}\\p{N}'’.-]*){0,4})" +
            "\\s+(recorded|reported|received|sold|opened|closed|a\\s+(?:enregistré|signalé|reçu|vendu|ouvert|fermé))(?!\\p{L})"
    )
    // Arabic lacks capitalization; limit the heuristic to an explicitly delimited actor.
    private val QUOTED_ARABIC_FRAME = Regex(
        "(?<!\\p{L})(سجّل|سجل|أفاد|افاد|استقبل|باع|فتح|أغلق|اغلق)\\s+[«“]([^»”]{2,72})[»”]"
    )
    private val PRONOUNS = setOf("he", "she", "it", "they", "we", "you", "i", "il", "elle", "ils", "elles", "nous", "vous")
    private data class ActorAnchor(val entity: String, val relation: String, val start: Int, val end: Int)
    private data class ActorFrame(val actor: ActorAnchor, val amounts: Set<String>,
                                  val dates: List<org.ecangi.agent.iaaa.cite.NumberMatch.CalendarDate>)

    private fun actorFrames(text: String): List<ActorFrame> =
        org.ecangi.agent.iaaa.cite.SentenceSplitter.split(text).flatMap { sentence ->
            fun anchors(regex: Regex, entity: Int, relation: Int) = regex.findAll(sentence).mapNotNull { m ->
                val name = normalize(m.groupValues[entity]).text
                RELATION[normalize(m.groupValues[relation]).text]?.takeUnless { name in PRONOUNS }?.let {
                    ActorAnchor(name, it, m.range.first, m.range.last + 1)
                }
            }
            val actors = (anchors(LATIN_FRAME, 1, 2) + anchors(QUOTED_ARABIC_FRAME, 2, 1)).sortedBy { it.start }.toList()
            actors.mapIndexed { i, actor ->
                val tail = sentence.substring(actor.end, actors.getOrNull(i + 1)?.start ?: sentence.length)
                val dates = org.ecangi.agent.iaaa.cite.NumberMatch.dates(tail).ifEmpty {
                    if (actors.size == 1) org.ecangi.agent.iaaa.cite.NumberMatch.dates(sentence.substring(0, actor.start))
                    else emptyList()
                }
                ActorFrame(actor, org.ecangi.agent.iaaa.cite.NumberTokens.extract(
                    org.ecangi.agent.iaaa.cite.NumberMatch.withoutDates(tail)), dates)
            }
        }

    /** Explicit same-relation actor swaps only. Names not parsed by these patterns are not inferred. */
    internal fun attributionConflict(claim: String, quotes: List<String>): String? {
        val frames = actorFrames(claim)
        if (frames.isEmpty()) return null
        val evidence = quotes.flatMap(::actorFrames)
        for (expected in frames) {
            val related = evidence.filter { it.actor.relation == expected.actor.relation }
            val sameActor = related.filter { it.actor.entity == expected.actor.entity }
            fun amountMatches(actual: ActorFrame) = expected.amounts.all {
                val match = org.ecangi.agent.iaaa.cite.NumberMatch.match(it, claim, actual.amounts, 2)
                match == org.ecangi.agent.iaaa.cite.NumberMatch.Kind.EXACT ||
                    match == org.ecangi.agent.iaaa.cite.NumberMatch.Kind.ROUNDED
            }
            fun dateMatches(actual: ActorFrame) = expected.dates.all { d -> actual.dates.any(d::supportedBy) }
            if (sameActor.any { amountMatches(it) && dateMatches(it) }) continue
            if (expected.dates.isNotEmpty() && sameActor.any { amountMatches(it) && it.dates.isNotEmpty() })
                return "date_attribution_mismatch"
            if (related.any { it.actor.entity != expected.actor.entity && amountMatches(it) && dateMatches(it) })
                return "entity_mismatch"
            if (related.isEmpty() && quotes.isNotEmpty() && (expected.amounts.isNotEmpty() || expected.dates.isNotEmpty()))
                return "entity_not_in_quote"
            if (sameActor.isNotEmpty() && expected.amounts.isNotEmpty())
                return "entity_quantity_not_in_quote"
        }
        return null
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
