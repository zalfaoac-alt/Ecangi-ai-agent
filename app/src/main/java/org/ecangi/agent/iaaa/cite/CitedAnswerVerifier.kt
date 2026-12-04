package org.ecangi.agent.iaaa.cite

/**
 * Industry pattern (Claude, ChatGPT, Perplexity): prose answer with [n] markers plus a separate
 * citation list. Citations require quotes from sources read in this request. Numeric checks allow
 * exact/rounded values, bounded arithmetic or the legacy fallback for certain page-level numbers.
 * Recognized calendar dates must be present as dates in the quotes; known entity/relation, unit,
 * range and polarity conflicts veto a numeric match. These checks are not general entailment.
 * Numeric research summaries backed by retained quotes are DERIVED, not directly sourced.
 */
object CitedAnswerVerifier {
    enum class Mode { CHAT, RESEARCH }
    enum class Status { SUPPORTED, DERIVED, UNVERIFIED, PLAIN }

    data class Citation(val n: Int, val sourceId: String?, val quote: String?)
    data class Segment(val text: String, val status: Status, val markers: List<Int>, val reason: String?)
    data class Result(
        val mode: Mode,
        val segments: List<Segment>,
        val validCitations: Map<Int, Citation>,
        val citationFailures: Map<Int, String>,
        /** The model's answer as written, markers included; empty only for hand-built results. */
        val answer: String = "",
        /** Citations that failed, exactly as the model gave them; shown by "Copy with sources". */
        val rejected: Map<Int, Citation> = emptyMap()
    ) {
        val supportedCount: Int get() = segments.count { it.status == Status.SUPPORTED }
        val unverifiedCount: Int get() = segments.count { it.status == Status.UNVERIFIED }
        /** Statements that carry facts (everything except plain connective prose). */
        val factualCount: Int get() = segments.count { it.status != Status.PLAIN }
        /** Prose without markers, line breaks kept; used for history, copy, read-aloud and chat display. */
        val plainText: String get() =
            if (answer.isBlank()) segments.joinToString(" ") { stripMarkers(replaceMissingMarkers(it.text, validCitations.keys)) }
            else answer.replace("\r\n", "\n").split('\n').joinToString("\n") { stripMarkers(replaceMissingMarkers(it, validCitations.keys)) }
                .replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Returns null when the quote is verbatim in that source, otherwise a reason code. */
    fun interface QuoteCheck {
        fun reasonOrNull(sourceId: String, quote: String): String?

        /**
         * The sourceId is only a pointer; the evidence is the verbatim quote. When the pointer is missing
         * or wrong, the page read in this request that contains the quote verbatim is returned, else null.
         */
        fun sourceFor(quote: String): String? = null
        fun expand(sourceId: String, quote: String): String = quote

        /** Numbers present anywhere in that page (canonical tokens); used only for years and long figures. */
        fun pageNumbers(sourceId: String): Set<String> = emptySet()
    }

    private val MARKER = Regex("\\[(\\d{1,2})]")

    fun replaceMissingMarkers(text: String, listed: Set<Int>): String =
        MARKER.replace(CitationMarkers.normalize(text)) { marker ->
            if (marker.groupValues[1].toInt() in listed) marker.value else "بدون مصدر"
        }

    fun stripMarkers(s: String): String =
        MARKER.replace(DANGLING.replace(PAREN_MARKER.replace(s, ""), "$1"), "")
            .replace(Regex("[ \\t]{2,}"), " ").replace(Regex("\\s+([.,;:!?)\u061F\u060C])"), "$1").trim()

    /** "… في [4])": a preposition that only points at a marker goes with the marker; other words are untouched. */
    private val DANGLING = Regex("[ \\t]+(?:في|من|انظر|in|from|see|dans|de|voir)[ \\t]*(\\[\\d{1,2}])(?=[ \\t]*(?:[)\\].,;:\u060C]|$))",
        RegexOption.MULTILINE)
    /** "([3])" — brackets that held only a marker. */
    private val PAREN_MARKER = Regex("[ \\t]*\\(\\s*\\[\\d{1,2}]\\s*\\)")

    fun verify(
        declaredMode: Mode,
        toolsUsed: Boolean,
        answer: String,
        citations: List<Citation>,
        quoteCheck: QuoteCheck,
        computedNumbers: Set<String> = emptySet()
    ): Result {
        val hasMarkers = MARKER.containsMatchIn(answer)
        val mode = if (toolsUsed || citations.isNotEmpty() || hasMarkers) Mode.RESEARCH else declaredMode
        val valid = linkedMapOf<Int, Citation>()
        val failures = linkedMapOf<Int, String>()
        val rejected = linkedMapOf<Int, Citation>()
        for ((n, group) in citations.groupBy { it.n }) {
            val accepted = mutableListOf<Citation>()
            var firstReason: String? = null
            for (c in group) {
                val id = c.sourceId?.trim().orEmpty()
                val quote = c.quote?.trim().orEmpty()
                val expanded = quoteCheck.expand(id, quote)
                val reason = when {
                    c.n !in 1..99 -> "bad_citation_number"
                    quote.isEmpty() -> "missing_quote"
                    id.isEmpty() -> "missing_source_id"
                    else -> quoteCheck.reasonOrNull(id, expanded)
                }
                val resolved = if (reason == null || c.n !in 1..99 || quote.isEmpty()) null
                    else quoteCheck.sourceFor(quote)?.takeIf { quoteCheck.reasonOrNull(it, quoteCheck.expand(it, quote)) == null }
                when {
                    reason == null -> accepted.add(c.copy(quote = if (expanded == quote) c.quote else expanded))
                    resolved != null -> accepted.add(c.copy(sourceId = resolved, quote = quoteCheck.expand(resolved, quote)))
                    else -> if (firstReason == null) firstReason = reason
                }
            }
            if (accepted.isNotEmpty()) {
                valid[n] = accepted.first().copy(quote = accepted.joinToString(" … ") { it.quote.orEmpty() })
            } else {
                failures[n] = requireNotNull(firstReason)
                rejected[n] = group.first()
            }
        }
        val computed = computedNumbers.mapNotNull { NumberTokens.canonical(it) }.toSet()
        var pagesCache: Set<String>? = null
        fun allPages(): Set<String> = pagesCache ?: valid.values.mapNotNull { it.sourceId }.distinct()
            .flatMap { quoteCheck.pageNumbers(it) }.toSet().also { pagesCache = it }
        val allQuoteTexts = valid.values.mapNotNull { it.quote }
        val allQuoted = allQuoteTexts.flatMap { NumberTokens.extract(NumberMatch.withoutDates(it)) }.toSet()
        val sourceChecker = org.ecangi.agent.iaaa.SourceSupportChecker()
        val segments = SentenceSplitter.split(answer).map { sentence ->
            val markers = MARKER.findAll(sentence).map { it.groupValues[1].toInt() }.distinct().toList()
            val claim = NumberTokens.stripListPrefix(MARKER.replace(sentence, " "))
            val numbers = NumberTokens.extract(NumberMatch.withoutDates(claim))
            val dates = NumberMatch.dates(claim)
            fun conflictWith(quotes: List<String>): String? =
                NumberMatch.calendarConflict(dates, quotes)
                    ?: (if (numbers.isEmpty() && sourceChecker.explicitlyOpposes(claim, quotes)) "quote_negates_claim"
                        else NumberMatch.explicitConflict(claim, quotes))
                    ?: sourceChecker.attributionConflict(claim, quotes)
            when {
                markers.isNotEmpty() -> {
                    val failed = markers.firstOrNull { it in failures }
                    val unknown = markers.firstOrNull { it !in valid && it !in failures }
                    when {
                        failed != null -> Segment(sentence, Status.UNVERIFIED, markers, failures.getValue(failed))
                        unknown != null -> Segment(sentence, Status.UNVERIFIED, markers, "unknown_citation")
                        else -> {
                            val quoteTexts = markers.mapNotNull { valid.getValue(it).quote }
                            val quoted = quoteTexts.flatMap { NumberTokens.extract(NumberMatch.withoutDates(it)) }.toSet()
                            val conflict = conflictWith(quoteTexts)
                            val pages = markers.mapNotNull { valid.getValue(it).sourceId }.distinct()
                                .flatMap { quoteCheck.pageNumbers(it) }.toSet()
                            if (conflict != null) Segment(sentence, Status.UNVERIFIED, markers, conflict)
                            else if (numbers.all { it in computed || NumberMatch.match(it, sentence, quoted, 2) != null ||
                                    (it in pages && NumberMatch.isContextFigure(it)) })
                                Segment(sentence, Status.SUPPORTED, markers, null)
                            // The figure is verbatim in another verified quote of this answer: wrongly numbered,
                            // still backed by evidence, so it counts as derived, not as supported.
                            else if (numbers.all { it in computed || it in quoted || it in allQuoted ||
                                    (it in pages && NumberMatch.isContextFigure(it)) }) {
                                val sharedConflict = conflictWith(allQuoteTexts)
                                if (sharedConflict != null) Segment(sentence, Status.UNVERIFIED, markers, sharedConflict)
                                else Segment(sentence, Status.DERIVED, markers, "number_in_other_citation")
                            } else Segment(sentence, Status.UNVERIFIED, markers, "number_not_in_quote")
                        }
                    }
                }
                mode == Mode.RESEARCH && (numbers.isNotEmpty() || dates.isNotEmpty()) -> {
                    val conflict = conflictWith(allQuoteTexts)
                    if (conflict != null) Segment(sentence, Status.UNVERIFIED, markers, conflict)
                    else if (numbers.all { it in computed || NumberMatch.match(it, sentence, allQuoted, 3) != null ||
                            (it in allPages() && NumberMatch.isYearToken(it)) })
                        Segment(sentence, Status.DERIVED, markers, "derived_from_cited")
                    else Segment(sentence, Status.UNVERIFIED, markers, "uncited_number")
                }
                else -> Segment(sentence, Status.PLAIN, markers, null)
            }
        }
        return Result(mode, segments, valid, failures, answer, rejected)
    }
}
