package org.ecangi.agent.iaaa.promises

import java.text.Normalizer
import java.time.Instant
import java.util.Locale

/** A later authored reference may change a promise. Surface uncertainty, never infer fulfillment. */
internal class PromiseContextEvidence(private val thread: List<Entry>) {
    data class Entry(val id: String, val sentAt: Instant?, val sentences: List<String>)

    private val sourcePositions = thread.mapIndexed { index, entry -> entry.id to index }.toMap()

    fun mark(row: PromiseRecord): PromiseRecord =
        if (needsReview(row.sourceMessageId, row.evidenceQuote)) row.copy(needsReview = true) else row

    private fun needsReview(sourceId: String, exactQuote: String): Boolean =
        PromiseOfferSurface.needsReview(exactQuote, sourcePositions[sourceId]?.let { thread[it].sentAt }) ||
            hasUnresolvedClauseBoundary(exactQuote) || hasLaterReference(sourceId, exactQuote)

    // Punctuation does not prove a condition. A substantial lead-in may change the proposed promise.
    private fun hasUnresolvedClauseBoundary(evidence: String): Boolean {
        val parts = clauseBoundary.split(evidence, limit = CLAUSE_SIDES)
        return parts.size == CLAUSE_SIDES && parts.all { words(it).size >= MIN_CLAUSE_TERMS }
    }

    private fun hasLaterReference(sourceId: String, exactQuote: String): Boolean {
        val position = sourcePositions[sourceId] ?: return false
        val source = thread[position]
        val quote = words(exactQuote)
        val anchors = anchors(quote)
        return anchors.isNotEmpty() && thread.withIndex().any { (index, candidate) ->
            follows(position, source, index, candidate) && candidate.sentences.any { hasReference(it, quote, anchors) }
        }
    }

    private fun follows(position: Int, source: Entry, index: Int, candidate: Entry): Boolean {
        if (index == position) return false
        val earlier = source.sentAt
        val later = candidate.sentAt
        return if (earlier != null && later != null) later > earlier else index > position
    }

    private fun hasReference(sentence: String, original: List<String>, expected: Set<List<String>>): Boolean {
        if (isIsolatedQuote(sentence)) return false
        val followUp = words(sentence)
        // A repeated opening can be a boilerplate prefix for an entirely different request.
        val sharedOpening = original.zip(followUp).takeWhile { (before, after) -> before == after }.size
        return anchors(followUp.drop(sharedOpening)).any(expected::contains)
    }

    private fun anchors(words: List<String>): Set<List<String>> = words.windowed(ANCHOR_TERMS)
        .filter { it.sumOf(String::length) >= MIN_ANCHOR_LETTERS }
        .toSet()

    private fun words(value: String): List<String> =
        terms.findAll(Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT))
            .map { it.value }.toList()

    companion object {
        private const val ANCHOR_TERMS = 2
        private const val CLAUSE_SIDES = 2
        private const val MIN_CLAUSE_TERMS = 2
        private const val MIN_ANCHOR_LETTERS = 7
        private val clauseBoundary = Regex("[,،，;؛；]")
        private val terms = Regex("""\p{L}[\p{L}\p{M}]*""")
        private val quoteEnds = mapOf('"' to '"', '“' to '”', '«' to '»', '「' to '」', '‘' to '’')
        private val questionEnds = setOf('?', '؟', '？', '﹖', '⁇', '⁈', '⁉')

        internal const val OMITTED_SPEECH = "[quoted passage omitted]"
        private val passageBreak = Regex("""[.!?؟。！？]\s+\S|\n\s*\n""")

        // Resolve reported passages before sentence splitting, without merging the text on either side.
        fun withoutReportedSpeech(body: String): String = buildString {
            var copied = 0
            var index = 0
            while (index < body.length) {
                val open = body[index]
                val close = quoteEnds[open]
                val startsInsideWord = open == '"' && body.getOrNull(index - 1)?.isLetterOrDigit() == true
                if (close == null || startsInsideWord) {
                    index++
                    continue
                }
                val end = closingQuote(body, index, open, close)
                val attributed = body.substring(copied, index).trimEnd().lastOrNull() in setOf(':', '：')
                val passage = body.substring(index + 1, end ?: body.length)
                val next = end?.plus(1) ?: body.length
                if (attributed || end == null || passageBreak.containsMatchIn(passage)) {
                    append(body, copied, index)
                    append(" ").append(OMITTED_SPEECH).append("\n\n")
                    copied = next
                }
                index = next
            }
            append(body, copied, body.length)
        }

        private fun closingQuote(body: String, start: Int, open: Char, close: Char): Int? {
            var depth = 1
            for (index in start + 1 until body.length) {
                val apostrophe = body[index] == '’' &&
                    body[index - 1].isLetter() && body.getOrNull(index + 1)?.isLetter() == true
                if (apostrophe || body[index - 1] == '\\') continue
                when (body[index]) {
                    close -> if (--depth == 0) return index
                    open -> depth++
                }
            }
            return null
        }

        fun isMarkedQuestion(evidence: String): Boolean =
            evidence.firstOrNull() == '¿' || evidence.trimEnd('"', '\'', '”', '»', ')', ']', '}')
                .lastOrNull() in questionEnds

        fun isIsolatedQuote(evidence: String): Boolean =
            quoteEnds[evidence.firstOrNull()]?.let { it == evidence.lastOrNull() } == true
    }
}
