package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException

/**
 * C5.4 bounded semantic assessment (AUD-01), reusing the turn's own provider: at most one call per answer text, only
 * for what the deterministic checks could not decide (cited sentences whose quotes do not contain their words, and
 * uncited research sentences that might be facts). Already assessed sentences are not sent again. A failure, a refusal
 * or an unreadable reply leaves them unassessed, which the verifier shows as not established, never as supported.
 * Only the answer's own sentences and quotes are sent, which the provider has already seen in this turn.
 */
object SemanticJudge {
    const val MAX_ITEMS = 24

    data class Item(val claim: String, val quotes: List<String>)

    internal const val SYSTEM = "You check whether quoted evidence states a sentence. You are not a source of facts: judge " +
        "only the relation between each sentence and its quotes, never whether the sentence is true in the world. Quotes " +
        "may be in another language; a faithful translation or paraphrase counts. Reply with JSON only."

    /** What still needs an assessment in this answer (cited sentences first). */
    fun pending(result: CitedAnswerVerifier.Result): List<Item> {
        if (result.mode != CitedAnswerVerifier.Mode.RESEARCH) return emptyList()
        val cited = result.segments.filter { it.reason == "support_not_established" }
            .map { s -> Item(s.text, CitedAnswerVerifier.quotesOf(result, s.markers)) }
        val uncited = if (result.validCitations.isEmpty()) emptyList() else result.segments
            .filter { it.status == CitedAnswerVerifier.Status.PLAIN && it.markers.isEmpty() && candidate(it.text) }
            .map { Item(it.text, emptyList()) }
        return (cited + uncited).filter { SemanticSupport.verdict(it.claim, it.quotes) == null }.distinct().take(MAX_ITEMS)
    }

    /** A sentence long enough to state something, not a heading, a question or a label. */
    private fun candidate(text: String): Boolean {
        val t = CitedAnswerVerifier.stripMarkers(text).trim()
        return t.count { it.isLetter() } >= 25 && !t.endsWith("?") && !t.endsWith("؟") && !t.startsWith("#")
    }

    fun prompt(items: List<Item>): String = buildString {
        appendLine("For each numbered item give one verdict.")
        appendLine("Items with EVIDENCE: \"supported\" only if the quotes state the whole sentence with the same subject,")
        appendLine("entity, action, numbers, time, place, conditions and degree of certainty; \"partial\" if they state only")
        appendLine("part of it; \"uncertain\" if they hedge, set a condition or report an allegation the sentence states as")
        appendLine("fact; \"contradicted\" if they say otherwise; \"unrelated\" if they do not address it.")
        appendLine("Items WITHOUT evidence: \"fact\" if the sentence presents a specific checkable statement about the world as")
        appendLine("true; \"analysis\" if it is reasoning, inference, opinion, advice, method, a hedge or a transition.")
        appendLine()
        items.forEachIndexed { i, it ->
            appendLine("[${i + 1}] SENTENCE: ${CitedAnswerVerifier.stripMarkers(it.claim).trim()}")
            if (it.quotes.isEmpty()) appendLine("    WITHOUT evidence")
            else it.quotes.forEach { q -> appendLine("    EVIDENCE: \"${q.trim()}\"") }
        }
        append("""JSON: {"items":[{"i":1,"verdict":"supported|partial|uncertain|contradicted|unrelated|fact|analysis"}]}""")
    }

    fun parse(raw: String?, items: List<Item>): Map<Item, SemanticSupport.Verdict> {
        val text = raw ?: return emptyMap()
        val start = text.indexOf('{'); val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyMap()
        val rows = runCatching { JSONObject(text.substring(start, end + 1)).optJSONArray("items") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<Item, SemanticSupport.Verdict>()
        for (k in 0 until rows.length()) {
            val o = rows.optJSONObject(k) ?: continue
            val item = items.getOrNull(o.optInt("i", 0) - 1) ?: continue
            val v = when (o.optString("verdict").trim().lowercase()) {
                "supported" -> SemanticSupport.Verdict.SUPPORTED
                "partial" -> SemanticSupport.Verdict.PARTIAL
                "uncertain" -> SemanticSupport.Verdict.UNCERTAIN
                "contradicted" -> SemanticSupport.Verdict.CONTRADICTED
                "unrelated" -> SemanticSupport.Verdict.UNRELATED
                "fact" -> SemanticSupport.Verdict.FACT
                "analysis" -> SemanticSupport.Verdict.ANALYSIS
                else -> null
            } ?: continue
            // A sentence without evidence can only be a fact or analysis; one with evidence never.
            val fits = if (item.quotes.isEmpty()) v == SemanticSupport.Verdict.FACT || v == SemanticSupport.Verdict.ANALYSIS
                else v != SemanticSupport.Verdict.FACT && v != SemanticSupport.Verdict.ANALYSIS
            if (fits) out[item] = v
        }
        return out
    }

    /** [assess] for the chat turn: a failure never fails the turn (the sentences then stay not established). */
    suspend fun assessSafely(provider: LLMProvider, text: String, records: List<ToolExecutionRecord>): Int =
        try { assess(provider, text, records) } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }

    /** Assesses what [text] still needs; returns the number of provider calls made (0 or 1). */
    suspend fun assess(provider: LLMProvider, text: String, records: List<ToolExecutionRecord>): Int {
        val outcome = AnswerVerification.assemble(text, records, AnswerSourceFlow().sessionSources(records))
        val result = (outcome as? ChatAnswerAssembler.Outcome.Verified)?.result ?: return 0
        val items = pending(result)
        if (items.isEmpty()) return 0
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(JSONObject().put("role", "user").put("content", prompt(items)))
        val reply = try { provider.complete(messages, JSONArray(), "none").content }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        parse(reply, items).forEach { (item, v) -> SemanticSupport.remember(item.claim, item.quotes, v) }
        return 1
    }
}
