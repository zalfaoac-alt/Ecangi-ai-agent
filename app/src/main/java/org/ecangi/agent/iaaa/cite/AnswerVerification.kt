package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/** Uses only current-turn page text when verifying an answer. */
internal object AnswerVerification {
    fun assemble(text: String, records: List<ToolExecutionRecord>,
                         sources: Map<String, String>, expectResearch: Boolean = false): ChatAnswerAssembler.Outcome {
        // A failed research attempt does not make the resulting factual prose ordinary chat.
        val toolsUsed = expectResearch || records.any { it.name == "read_web_page" || it.name == "web_search" }
        val computed = records.filter { it.name == "arithmetic" && it.success }
            .mapNotNull { runCatching { JSONObject(it.output).get("result").toString() }.getOrNull() }
            .toSet()
        val checker = SourceSupportChecker()
        val exactBlocks = records.asSequence().filter { it.success && it.name == "read_web_page" }
            .mapNotNull { record ->
                val body = AnswerEnvelopeParser.singleObjectOrNull(record.output) ?: return@mapNotNull null
                if (body.opt("success") != true || body.opt("httpCode") != 200 ||
                    body.opt("truncated") != false || body.opt("extractor") != "jsoup")
                    return@mapNotNull null
                val id = body.opt("sourceId") as? String ?: return@mapNotNull null
                val page = body.opt("text") as? String ?: return@mapNotNull null
                id to page
            }.groupBy({ it.first }, { it.second }).mapNotNull { (id, texts) ->
                texts.distinct().singleOrNull()?.takeIf { it == sources[id] }
                    ?.let { id to VerbatimPassageProof.blocks(it) }
            }.toMap()
        val quoteCheck = object : CitedAnswerVerifier.QuoteCheck {
            private val cachedQuotes = mutableMapOf<Pair<String, String>, SourceSupportChecker.Result>()
            private fun lookup(sourceId: String, quote: String) = cachedQuotes.getOrPut(sourceId to quote) {
                checker.checkLiteralQuote(sourceId, quote, sources)
            }

            override fun displayedQuote(sourceId: String, quote: String): String =
                lookup(sourceId, quote).quote.orEmpty()

            override fun reasonOrNull(sourceId: String, quote: String): String? {
                val r = lookup(sourceId, quote)
                return if (r.status == "SUPPORTED") null else (r.reason ?: "no_matching_quote")
            }
            override fun sourceFor(quote: String): String? =
                sources.keys.filter { reasonOrNull(it, expand(it, quote)) == null }.singleOrNull()

            override fun provesVerbatimStatement(sourceId: String, originalQuote: String, assertion: String): Boolean =
                exactBlocks[sourceId]?.let { VerbatimPassageProof.matches(it, originalQuote, assertion) } == true

            override fun expand(sourceId: String, quote: String): String {
                if (lookup(sourceId, quote).reason != "quote_too_short") return quote
                val page = sources[sourceId] ?: return quote
                if (quote.isBlank()) return quote
                val candidates = page.lineSequence().filter { it.contains(quote) }.flatMap { line ->
                    sequenceOf(line) + Regex("""[^.!?。！？]+(?:[.!?。！？]+(?=\s|$)|$)""")
                        .findAll(line).map { it.value.trim() }
                }
                return candidates.firstOrNull { it.length <= 300 && it.contains(quote) &&
                    lookup(sourceId, it).status == "SUPPORTED" }
                    ?: QuoteWidening.widen(page, quote) {
                        lookup(sourceId, it).status == "SUPPORTED" } ?: quote
            }

            private val numbersByPage = mutableMapOf<String, Set<String>>()
            override fun pageNumbers(sourceId: String): Set<String> =
                numbersByPage.getOrPut(sourceId) { sources[sourceId]?.let { NumberTokens.extract(it) } ?: emptySet() }
        }
        return if (text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER)
            ChatAnswerAssembler.Outcome.Legacy(text)
        else ChatAnswerAssembler.assemble(text, toolsUsed, quoteCheck, computed)
    }
}
