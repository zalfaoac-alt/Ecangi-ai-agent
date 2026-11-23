package org.ecangi.agent.iaaa.cite

/**
 * Industry pattern (Claude, ChatGPT, Perplexity): prose answer with [n] markers plus a separate
 * citation list. Ignacio is stricter: a cited sentence is SUPPORTED only when every cited quote is
 * verbatim in a source read in this request AND every number in the sentence appears in its quotes
 * (or in an arithmetic-tool result). A research sentence without markers whose numbers all appear in
 * this answer's verified quotes is DERIVED (a summary of cited figures); any other uncited number is
 * UNVERIFIED.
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
        val answer: String = ""
    ) {
        val supportedCount: Int get() = segments.count { it.status == Status.SUPPORTED }
        val unverifiedCount: Int get() = segments.count { it.status == Status.UNVERIFIED }
        /** Statements that carry facts (everything except plain connective prose). */
        val factualCount: Int get() = segments.count { it.status != Status.PLAIN }
        /** Prose without markers, line breaks kept; used for history, copy, read-aloud and chat display. */
        val plainText: String get() =
            if (answer.isBlank()) segments.joinToString(" ") { stripMarkers(it.text) }
            else answer.replace("\r\n", "\n").split('\n').joinToString("\n") { stripMarkers(it) }
                .replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Returns null when the quote is verbatim in that source, otherwise a reason code. */
    fun interface QuoteCheck {
        fun reasonOrNull(sourceId: String, quote: String): String?
    }

    private val MARKER = Regex("\\[(\\d{1,2})]")

    fun stripMarkers(s: String): String =
        MARKER.replace(s, "").replace(Regex("[ \\t]{2,}"), " ").replace(Regex("\\s+([.,;:!?\u061F\u060C])"), "$1").trim()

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
        for (c in citations) {
            if (c.n in valid || c.n in failures) {
                valid.remove(c.n)
                failures[c.n] = "duplicate_citation"
                continue
            }
            val id = c.sourceId?.trim().orEmpty()
            val quote = c.quote?.trim().orEmpty()
            val reason = when {
                c.n !in 1..99 -> "bad_citation_number"
                id.isEmpty() -> "missing_source_id"
                quote.isEmpty() -> "missing_quote"
                else -> quoteCheck.reasonOrNull(id, quote)
            }
            if (reason == null) valid[c.n] = c else failures[c.n] = reason
        }
        val computed = computedNumbers.mapNotNull { NumberTokens.canonical(it) }.toSet()
        val allQuoted = valid.values.flatMap { NumberTokens.extract(it.quote.orEmpty()) }.toSet()
        val segments = SentenceSplitter.split(answer).map { sentence ->
            val markers = MARKER.findAll(sentence).map { it.groupValues[1].toInt() }.distinct().toList()
            val numbers = NumberTokens.extract(NumberTokens.stripListPrefix(MARKER.replace(sentence, " ")))
            when {
                markers.isNotEmpty() -> {
                    val failed = markers.firstOrNull { it in failures }
                    val unknown = markers.firstOrNull { it !in valid && it !in failures }
                    when {
                        failed != null -> Segment(sentence, Status.UNVERIFIED, markers, failures.getValue(failed))
                        unknown != null -> Segment(sentence, Status.UNVERIFIED, markers, "unknown_citation")
                        else -> {
                            val quoted = markers.flatMap { NumberTokens.extract(valid.getValue(it).quote.orEmpty()) }.toSet()
                            if (numbers.all { it in quoted || it in computed })
                                Segment(sentence, Status.SUPPORTED, markers, null)
                            else Segment(sentence, Status.UNVERIFIED, markers, "number_not_in_quote")
                        }
                    }
                }
                mode == Mode.RESEARCH && numbers.isNotEmpty() ->
                    if (numbers.all { it in allQuoted || it in computed })
                        Segment(sentence, Status.DERIVED, markers, "derived_from_cited")
                    else Segment(sentence, Status.UNVERIFIED, markers, "uncited_number")
                else -> Segment(sentence, Status.PLAIN, markers, null)
            }
        }
        return Result(mode, segments, valid, failures, answer)
    }
}
