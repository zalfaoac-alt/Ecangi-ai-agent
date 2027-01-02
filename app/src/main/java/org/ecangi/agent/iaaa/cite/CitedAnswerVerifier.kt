package org.ecangi.agent.iaaa.cite

/**
 * Industry pattern (Claude, ChatGPT, Perplexity): prose answer with [n] markers plus a separate
 * citation list. Ignacio is stricter: a cited sentence is SUPPORTED only when every retained quote is
 * verbatim in a source read in this request AND every number in the sentence appears in its quotes
 * (exactly, rounded to the shown precision, or as a difference, ratio or percentage of two quoted
 * numbers: see NumberMatch) or in an arithmetic-tool result. A research sentence without markers whose numbers all
 * appear in
 * this answer's verified quotes is DERIVED (a summary of cited figures); any other uncited number is
 * UNVERIFIED.
 */
object CitedAnswerVerifier {
    enum class Mode { CHAT, RESEARCH }
    /** INFERRED: the answer's own conclusion, said as such; neither a fact with evidence nor an unverified one. */
    enum class Status { SUPPORTED, DERIVED, INFERRED, UNVERIFIED, PLAIN }

    data class Citation(val n: Int, val sourceId: String?, val quote: String?)
    /** [basis] (C5.4) of a SUPPORTED sentence: "lexical" (its words are in its quotes) or "semantic_assessment" (the
     *  assessment found that the quotes state it; the quotes remain the evidence). Null for any other status. */
    data class Segment(val text: String, val status: Status, val markers: List<Int>, val reason: String?,
        val basis: String? = null)
    data class Result(
        val mode: Mode,
        val segments: List<Segment>,
        val validCitations: Map<Int, Citation>,
        val citationFailures: Map<Int, String>,
        /** The model's answer as written, markers included; empty only for hand-built results. */
        val answer: String = "",
        /** Citations that failed, exactly as the model gave them; shown by "Copy with sources". */
        val rejected: Map<Int, Citation> = emptyMap(),
        /** C5.1: every accepted (source, quote) pair of a marker, each quote bound to its own source. [validCitations]
         *  holds the first source of a marker with only that source's quotes. Empty for results saved before C5. */
        val bound: Map<Int, List<Citation>> = emptyMap(),
        /** Source classification from a successful current-turn native memory receipt, not a citation verdict. */
        val memorySourceLanguage: String? = null,
        /** SRC-11: a research answer that also drew on the owner's private material (his memory, phone or apps). */
        val usedPrivate: Boolean = false
    ) {
        val supportedCount: Int get() = segments.count { it.status == Status.SUPPORTED }
        val unverifiedCount: Int get() = segments.count { it.status == Status.UNVERIFIED }
        /** Statements that carry facts: not connective prose, not its own conclusions. */
        val factualCount: Int get() = segments.count { it.status != Status.PLAIN && it.status != Status.INFERRED }
        /** Prose without markers, line breaks kept; used for history, copy, read-aloud and chat display. */
        val plainText: String get() =
            if (answer.isBlank()) segments.joinToString(" ") { stripMarkers(it.text) }
            else answer.replace("\r\n", "\n").split('\n').joinToString("\n") { stripMarkers(it) }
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

        /** C5.4: the full text of that page read in this request ("" when unknown: the name check is then skipped). */
        fun pageText(sourceId: String): String = ""

        /** C5.6: years the page declares for itself (publication, revision); self-declared, never proof. */
        fun declaredYears(sourceId: String): List<Int> = emptyList()

        /**
         * C5.4: the semantic assessment of [claim] against [quotes] in this turn (SemanticJudge), or null when none.
         */
        fun assessment(claim: String, quotes: List<String>): SemanticSupport.Verdict? = null
    }

    private val MARKER = Regex("\\[(\\d{1,3})]")
    /** The numbers of the pages a text names, in order. */
    fun markersIn(text: String): List<Int> = MARKER.findAll(text).map { it.groupValues[1].toInt() }.toList()

    /** The quotes of [markers], each as written in its own source. */
    fun quotesOf(result: Result, markers: List<Int>): List<String> = markers.flatMap { n ->
        result.bound[n]?.mapNotNull { it.quote } ?: listOfNotNull(result.validCitations[n]?.quote)
    }

    /** Quotes of this answer that contain a figure of [sentence] (all quotes when none does). */
    fun related(bound: Map<Int, List<Citation>>, sentence: String): List<String> {
        val all = bound.values.flatten().mapNotNull { it.quote }.distinct()
        val figures = NumberTokens.extract(sentence)
        return all.filter { q -> NumberTokens.extract(q).any { it in figures } }.ifEmpty { all }
    }

    /**
     * The evidence a segment was (or must be) assessed against: its own quotes, plus related quotes for a derivation.
     */
    fun evidenceOf(result: Result, s: Segment): List<String> =
        if (s.reason == "derivation_not_established" || s.markers.isEmpty())
            (quotesOf(result, s.markers) + related(result.bound, s.text)).distinct()
        else quotesOf(result, s.markers)

    fun stripMarkers(s: String): String =
        MARKER.replace(DANGLING.replace(PAREN_MARKER.replace(s, ""), "$1"), "")
            .replace(Regex("[ \\t]{2,}"), " ").replace(Regex("\\s+([.,;:!?)\u061F\u060C])"), "$1").trim()

    /** "… في [4])": a preposition that only points at a marker goes with the marker; other words are untouched. */
    private val DANGLING = Regex(
        "[ \\t]+(?:في|من|انظر|in|from|see|dans|de|voir)[ \\t]*(\\[\\d{1,3}])(?=[ \\t]*(?:[)\\].,;:\u060C]|$))",
        RegexOption.MULTILINE)
    /** "([3])" — brackets that held only a marker. */
    private val PAREN_MARKER = Regex("[ \\t]*\\(\\s*\\[\\d{1,3}]\\s*\\)")

    /** C5.4: the sentence passed every check; it is SUPPORTED only when its quotes are shown to state it. */
    private fun positive(sentence: String, quotes: List<String>, markers: List<Int>, check: QuoteCheck): Segment {
        if (SemanticSupport.literallyStated(sentence, quotes)) return Segment(
            sentence, Status.SUPPORTED, markers, null, "lexical")
        return when (val v = check.assessment(sentence, quotes)) {
            null -> Segment(sentence, Status.UNVERIFIED, markers, "support_not_established")
            SemanticSupport.Verdict.SUPPORTED -> Segment(sentence, Status.SUPPORTED, markers, null,
                "semantic_assessment")
            SemanticSupport.Verdict.INFERENCE -> Segment(sentence, Status.INFERRED, markers, null)
            else -> Segment(sentence, Status.UNVERIFIED, markers, SemanticSupport.reasonFor(v))
        }
    }

    /**
     * C5.5 (Batch 3): a figure found in another quote is derived only if that evidence is shown to state the sentence.
     */
    private fun derived(sentence: String, evidence: List<String>, markers: List<Int>, check: QuoteCheck,
        reason: String): Segment {
        if (SemanticSupport.literallyStated(sentence, evidence)) return Segment(
            sentence, Status.DERIVED, markers, reason)
        return when (val v = check.assessment(sentence, evidence)) {
            null -> Segment(sentence, Status.UNVERIFIED, markers, "derivation_not_established")
            SemanticSupport.Verdict.SUPPORTED -> Segment(sentence, Status.DERIVED, markers, reason)
            SemanticSupport.Verdict.INFERENCE -> Segment(sentence, Status.INFERRED, markers, null)
            else -> Segment(sentence, Status.UNVERIFIED, markers, SemanticSupport.reasonFor(v))
        }
    }

    fun verify(
        declaredMode: Mode,
        toolsUsed: Boolean,
        answer: String,
        citations: List<Citation>,
        quoteCheck: QuoteCheck,
        computedNumbers: Set<String> = emptySet(),
        currentYear: Int = java.time.Year.now().value,
        /** C5 final closure (B): the turn's complete arithmetic receipts. [computedNumbers] alone binds nothing. */
        receipts: List<ArithmeticReceipts.Receipt> = emptyList()
    ): Result {
        val hasMarkers = MARKER.containsMatchIn(answer)
        val mode = if (toolsUsed || citations.isNotEmpty() || hasMarkers) Mode.RESEARCH else declaredMode
        val binding = CitationBinding.bind(citations, quoteCheck)
        val evidence = SentenceEvidence(binding, quoteCheck, currentYear, receipts, mode)
        val segments = SentenceSplitter.split(answer).map(evidence::segment)
        return Result(mode, segments, binding.valid, binding.failures, answer, binding.rejected, binding.bound)
    }
    private data class SentenceInput(val sentence: String, val markers: List<Int>, val numbers: Set<String>,
        val computed: Set<String>)

    private class SentenceEvidence(private val binding: CitationBinding.Bound, private val quoteCheck: QuoteCheck,
                                   private val currentYear: Int, private val receipts: List<ArithmeticReceipts.Receipt>,
                                   private val mode: Mode) {
        private val bound = binding.bound
        private var pagesCache: Set<String>? = null
        private fun allPages(): Set<String> = pagesCache ?: binding.valid.values.mapNotNull { it.sourceId }.distinct()
            .flatMap { quoteCheck.pageNumbers(it) }.toSet().also { pagesCache = it }
        private val allQuoted = bound.values.flatten().flatMap { NumberTokens.extract(it.quote.orEmpty()) }.toSet()
        private fun quotes(markers: List<Int>) = markers.flatMap { n -> bound[n].orEmpty().map { it.quote.orEmpty() } }

        fun segment(sentence: String): Segment {
            val markers = MARKER.findAll(sentence).map { it.groupValues[1].toInt() }.distinct().toList()
            val numbers = NumberTokens.extract(NumberTokens.stripListPrefix(MARKER.replace(sentence, " ")))
            val quoted = if (markers.isEmpty()) allQuoted
                else markers.flatMap { n -> bound[n].orEmpty() }.flatMap { NumberTokens.extract(it.quote.orEmpty()) }
                    .toSet()
            val computed = ArithmeticReceipts.boundResults(receipts, quoted)
                .let { r -> numbers.filter { ArithmeticReceipts.contains(r, it) }.toSet() }
            val input = SentenceInput(sentence, markers, numbers, computed)
            return if (markers.isNotEmpty()) marked(input) else unmarked(input)
        }

        private fun marked(input: SentenceInput): Segment {
            val sentence = input.sentence
            val markers = input.markers
            val failed = markers.firstOrNull { it in binding.failures }
            val unknown = markers.firstOrNull { it !in binding.valid && it !in binding.failures }
            return when {
                failed != null -> Segment(sentence, Status.UNVERIFIED, markers, binding.failures.getValue(failed))
                unknown != null -> Segment(sentence, Status.UNVERIFIED, markers, "unknown_citation")
                else -> doubted(input) ?: markedNumbers(input)
            }
        }

        /** Null when nothing stands against the sentence, or when the assessment read both and settled the doubt. */
        private fun doubted(input: SentenceInput): Segment? {
            val (sentence, markers, numbers) = input
            val sources = bound.sourcesOf(markers)
            val doubt = EvidenceDoubts.of(sentence, numbers, quotes(markers), sources.map { quoteCheck.pageText(it) },
                EvidenceDoubts.Years(currentYear, sources.flatMap { quoteCheck.declaredYears(it) })) ?: return null
            val verdict = if (doubt.wording) quoteCheck.assessment(sentence, quotes(markers)) else null
            return when (verdict) {
                SemanticSupport.Verdict.SUPPORTED -> null
                SemanticSupport.Verdict.INFERENCE -> Segment(sentence, Status.INFERRED, markers, null)
                else -> Segment(sentence, Status.UNVERIFIED, markers, verdict?.let(SemanticSupport::reasonFor) ?:
                    doubt.reason)
            }
        }

        private fun markedNumbers(input: SentenceInput): Segment {
            val (sentence, markers, numbers) = input
            val quoted = quotes(markers).flatMap { NumberTokens.extract(it) }.toSet()
            val pages = bound.sourcesOf(markers).flatMap { quoteCheck.pageNumbers(it) }.toSet()
            val days = NumberMatch.dateDays(sentence)
            // Outside the quote, only a year or a date's day may come from the page.
            return when {
                numbers.all { it in input.computed || NumberMatch.match(it, sentence, quoted, 2) != null ||
                    dateOnPage(it, pages, days) } -> positive(sentence, quotes(markers), markers, quoteCheck)
                numbers.all { inAnswer(it, input.computed, quoted) } ->
                    derived(sentence, (quotes(markers) + related(bound, sentence)).distinct(), markers, quoteCheck,
                        "number_in_other_citation")
                quoteCheck.assessment(sentence, quotes(markers)) == SemanticSupport.Verdict.INFERENCE ->
                    Segment(sentence, Status.INFERRED, markers, null)
                numbers.all { inAnswer(it, input.computed, quoted) || it in pages } ->
                    Segment(sentence, Status.UNVERIFIED, markers, "figure_outside_quote")
                numbers.any { it in quoted || it in input.computed } ->
                    Segment(sentence, Status.UNVERIFIED, markers, "partially_supported")
                else -> Segment(sentence, Status.UNVERIFIED, markers, "number_not_in_quote")
            }
        }

        private fun inAnswer(number: String, computed: Set<String>, quoted: Set<String>) =
            number in computed || number in quoted || number in allQuoted

        private fun unmarked(input: SentenceInput): Segment {
            val sentence = input.sentence
            val markers = input.markers
            return when {
                mode == Mode.RESEARCH && ArithmeticReceipts.isExpression(sentence) ->
                    if (ArithmeticReceipts.shown(sentence, receipts) != null) Segment(
                        sentence, Status.DERIVED, markers, "calculation")
                    else Segment(sentence, Status.UNVERIFIED, markers, "calculation_not_established")
                mode == Mode.RESEARCH && input.numbers.isNotEmpty() -> uncitedNumbers(input)
                mode == Mode.RESEARCH && SemanticJudge.candidate(sentence) ->
                    when (quoteCheck.assessment(sentence, emptyList())) {
                        SemanticSupport.Verdict.ANALYSIS -> Segment(sentence, Status.PLAIN, markers, null)
                        SemanticSupport.Verdict.INFERENCE -> Segment(sentence, Status.INFERRED, markers, null)
                        SemanticSupport.Verdict.FACT -> Segment(sentence, Status.UNVERIFIED, markers, "uncited_fact")
                        else -> Segment(sentence, Status.UNVERIFIED, markers, "not_assessed")
                    }
                else -> Segment(sentence, Status.PLAIN, markers, null)
            }
        }

        private fun onUncitedPage(number: String, sentence: String): Boolean =
            number in allPages() && (NumberMatch.isYearToken(number) || number in NumberMatch.dateDays(sentence))

        private fun uncitedNumbers(input: SentenceInput): Segment {
            val (sentence, markers, numbers) = input
            val supported = numbers.all { it in input.computed } ||
                numbers.all { it in input.computed || NumberMatch.match(it, sentence, allQuoted, 3) != null ||
                    onUncitedPage(it, sentence) }
            return if (supported) derived(sentence, related(bound, sentence), markers, quoteCheck, "derived_from_cited")
            else if (quoteCheck.assessment(sentence, emptyList()) == SemanticSupport.Verdict.INFERENCE)
                Segment(sentence, Status.INFERRED, markers, null)
            else Segment(sentence, Status.UNVERIFIED, markers, "uncited_number")
        }
    }
}

private fun dateOnPage(number: String, pages: Set<String>, days: Set<String>) =
    number in pages && (NumberMatch.isYearToken(number) || number in days)

private fun Map<Int, List<CitedAnswerVerifier.Citation>>.sourcesOf(markers: List<Int>) = markers.flatMap {
    n -> this[n].orEmpty().mapNotNull { it.sourceId } }.distinct()
