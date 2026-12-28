package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.json.JSONArray

/** Uses only current-turn page text when verifying an answer. */
internal object AnswerVerification {
    private val YEAR = Regex("(?<!\\d)(?:18|19|20)\\d{2}(?!\\d)")

    fun assemble(text: String, records: List<ToolExecutionRecord>,
                         sources: Map<String, String>, expectResearch: Boolean = false,
                         turn: String? = null): ChatAnswerAssembler.Outcome {
        val toolsUsed = expectResearch || records.any {
            it.success && (it.name == "read_web_page" || it.name == "web_search")
        }
        val computed = records.filter { it.name == "arithmetic" && it.success && it.transportSuccess }
            .mapNotNull { runCatching { JSONObject(it.output).get("result").toString() }.getOrNull() }
            .toSet()
        val scope = SemanticJudge.scopeOf(records, turn)
        // C5 final closure (B): every complete, consistent receipt of this turn's calculator, in order.
        val receipts = records.filter { it.name == "arithmetic" && it.success && it.transportSuccess }.mapNotNull { ArithmeticReceipts.parse(it.output) }
        val checker = SourceSupportChecker()
        // C5.6: the dates a page declares for itself (read_web_page "page"), by sourceId; self-declared, not proof.
        val declared = records.filter { it.success && it.name == "read_web_page" }.mapNotNull { r ->
            runCatching { JSONObject(r.output) }.getOrNull()?.let { o ->
                val page = o.optJSONObject("declared") ?: o.optJSONObject("page") ?: return@let null
                o.optString("sourceId").takeIf { it.isNotBlank() && it != "null" }?.let { id ->
                    id to listOf("published", "modified").mapNotNull { k -> YEAR.find(page.optString(k))?.value?.toInt() }
                }
            }
        }.toMap()
        val quoteCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String): String? {
                val r = checker.checkLiteralQuote(sourceId, quote, sources)
                return if (r.status == "SUPPORTED") null else (r.reason ?: "no_matching_quote")
            }
            override fun sourceFor(quote: String): String? =
                sources.keys.firstOrNull { reasonOrNull(it, expand(it, quote)) == null }

            override fun expand(sourceId: String, quote: String): String {
                if (checker.checkLiteralQuote(sourceId, quote, sources).reason !in setOf("quote_too_short", "quote_cut")) return quote
                val page = sources[sourceId] ?: return quote
                if (quote.isBlank()) return quote
                val candidates = page.lineSequence().filter { it.contains(quote) }.flatMap { line ->
                    sequenceOf(line) + Regex("""[^.!?。！？]+(?:[.!?。！？]+(?=\s|$)|$)""")
                        .findAll(line).map { it.value.trim() }
                }
                return candidates.firstOrNull { it.length <= 300 && it.contains(quote) &&
                    checker.checkLiteralQuote(sourceId, it, sources).status == "SUPPORTED" }
                    ?: QuoteWidening.widen(page, quote) {
                        checker.checkLiteralQuote(sourceId, it, sources).status == "SUPPORTED" } ?: quote
            }

            private val numbersByPage = mutableMapOf<String, Set<String>>()
            override fun pageNumbers(sourceId: String): Set<String> =
                numbersByPage.getOrPut(sourceId) { sources[sourceId]?.let { NumberTokens.extract(it) } ?: emptySet() }

            override fun pageText(sourceId: String): String = sources[sourceId].orEmpty()

            override fun declaredYears(sourceId: String): List<Int> = declared[sourceId].orEmpty()

            // C5.4: verdicts of this turn only (scope = the turn's own tool records).
            override fun assessment(claim: String, quotes: List<String>) = SemanticSupport.verdict(scope, claim, quotes)
        }
        if (text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER)
            return ChatAnswerAssembler.Outcome.Legacy(text)
        val initial = ChatAnswerAssembler.assemble(text, toolsUsed, quoteCheck, computed, receipts)
        val result = (initial as? ChatAnswerAssembler.Outcome.Verified)?.result ?: return initial
        // Missing numeric markers can be repaired using literal passages from pages actually fetched this turn.
        // The normal verifier still checks units, polarity, dates, and semantic support (including translations).
        // A matching number alone never counts as positive support.
        val fetched = AnswerSourceFlow().sessionSources(records).filter { (id, page) -> sources[id] == page }
        val repaired = recoverNumericLinks(result, fetched, quoteCheck) ?: return initial
        return ChatAnswerAssembler.assemble(repaired, toolsUsed, quoteCheck, computed, receipts)
    }

    private fun recoverNumericLinks(result: CitedAnswerVerifier.Result, fetched: Map<String, String>,
                                    check: CitedAnswerVerifier.QuoteCheck): String? {
        if (result.mode != CitedAnswerVerifier.Mode.RESEARCH || fetched.isEmpty()) return null
        val citations = (result.bound.values.flatten() + result.rejected.values).toMutableList()
        val used = (citations.map { it.n } + result.segments.flatMap { it.markers }).toMutableSet()
        val inserts = mutableListOf<Pair<Int, String>>()
        var cursor = 0
        for (segment in result.segments) {
            val at = result.answer.indexOf(segment.text, cursor)
            if (at < 0) continue
            cursor = at + segment.text.length
            if (inserts.size >= 24 || segment.status != CitedAnswerVerifier.Status.UNVERIFIED ||
                segment.reason !in setOf("uncited_number", "figure_outside_quote", "derivation_not_established") ||
                segment.markers.any { it !in result.validCitations }) continue
            val claim = CitedAnswerVerifier.stripMarkers(segment.text)
            val numbers = NumberTokens.extract(NumberTokens.stripListPrefix(claim))
            if (numbers.isEmpty()) continue
            val allowed = if (segment.markers.isEmpty()) fetched.keys
                else segment.markers.flatMap { result.bound[it].orEmpty().mapNotNull { c -> c.sourceId } }.toSet()
            val words = SemanticSupport.words(claim).toSet()
            // First preserve the ordinary single-sentence path. Only if it cannot bind the claim, try a
            // bounded contiguous excerpt spanning adjacent cells/lines of the SAME current-turn fetched page.
            fun candidates(fragmented: Boolean) = fetched.asSequence().filter { it.key in allowed }.flatMap { (id, page) ->
                val bounded = page.take(100_000)
                val passages = if (fragmented) adjacentPassages(bounded, numbers)
                    else SentenceSplitter.split(bounded).asSequence()
                passages.filter { q -> q.length in 20..700 && numbers.all { it in NumberTokens.extract(q) } &&
                    check.reasonOrNull(id, q) == null &&
                    !QuotePolarity.conflicts(claim, listOf(q)) &&
                    !QuoteFinancialMetric.conflicts(claim, numbers, listOf(q)) &&
                    ClaimEvidence.veto(claim, listOf(q), listOf(page), java.time.Year.now().value, check.declaredYears(id)) == null }
                    .map { q -> CitedAnswerVerifier.Citation(0, id, q) }
            }
            val order = compareBy<CitedAnswerVerifier.Citation> {
                if (SemanticSupport.literallyStated(claim, listOf(it.quote.orEmpty()))) 1 else 0
            }.thenBy { SemanticSupport.words(it.quote.orEmpty()).count { w -> w in words } }
                .thenBy { -it.quote.orEmpty().length }
            val candidate = candidates(false).maxWithOrNull(order)
                ?: candidates(true).maxWithOrNull(order) ?: continue
            val n = (1..99).firstOrNull { it !in used } ?: break
            used += n
            citations += candidate.copy(n = n)
            inserts += cursor to " [$n]"
        }
        if (inserts.isEmpty()) return null
        val answer = StringBuilder(result.answer)
        inserts.asReversed().forEach { (at, marker) -> answer.insert(at, marker) }
        return JSONObject().put("mode", "research").put("answer", answer.toString())
            .put("citations", JSONArray(citations.map { c -> JSONObject().put("n", c.n)
                .put("sourceId", c.sourceId ?: JSONObject.NULL).put("quote", c.quote ?: JSONObject.NULL) })).toString()
    }

    /**
     * HTML tables are extracted as separate cell-sized lines, often with only a number in the value cell.
     * Recover a verbatim contiguous passage including the preceding label(s), not a fabricated sentence.
     * Bound the search by both fragment count and text length. The caller still performs every ordinary
     * literal, numeric, contextual and semantic check; these are candidates, never positive verdicts.
     */
    private fun adjacentPassages(page: String, needed: Set<String>): Sequence<String> = sequence {
        data class Part(val text: String, val start: Int, val end: Int, val numbers: Set<String>)
        var cursor = 0
        val parts = SentenceSplitter.split(page).mapNotNull { fragment ->
            val at = page.indexOf(fragment, cursor)
            if (at < 0) null else {
                cursor = at + fragment.length
                Part(fragment, at, cursor, NumberTokens.extract(fragment))
            }
        }
        for (i in parts.indices) {
            val first = parts[i]
            if (first.numbers.none { it in needed }) continue
            val covered = mutableSetOf<String>()
            val firstChar = NumberTokens.normalizeDigits(first.text.trimStart()).firstOrNull()
            val amountCell = firstChar?.let { it.isDigit() || it in "+-−" } == true
            // A value cell alone does not identify what it measures. Retain at least one preceding
            // fragment when a nearby label is available, e.g. "Euro\n\n96,370.33 LBP".
            val lead = amountCell && i > 0 && parts[i - 1].text.any(Char::isLetter) &&
                parts[i - 1].numbers.none { it in needed }
            for (j in i until minOf(parts.size, i + 16)) {
                if (parts[j].end - first.start > 700) break
                covered.addAll(parts[j].numbers)
                if (!covered.containsAll(needed)) continue
                for (start in maxOf(0, i - 3)..i) {
                    if (lead && start == i) continue
                    if (j - start >= 16) continue
                    val length = parts[j].end - parts[start].start
                    if (length in 20..700) yield(page.substring(parts[start].start, parts[j].end))
                }
                break
            }
        }
    }
}
