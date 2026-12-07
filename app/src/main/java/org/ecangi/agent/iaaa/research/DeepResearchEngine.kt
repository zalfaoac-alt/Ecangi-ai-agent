package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.EnvelopeReplyGuard
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.cite.ClaimEvidence
import org.ecangi.agent.iaaa.cite.DeepAnalysis
import org.ecangi.agent.iaaa.cite.SemanticSupport
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * R2 deep research, ported from dzhng/deep-research (MIT licence, github.com/dzhng/deep-research):
 * generate search queries -> read the results -> extract learnings and follow-up questions -> recurse
 * with half the breadth until the depth is used -> write the report.
 * Eagle changes: every learning must carry a verbatim quote found in the page it cites (otherwise it is
 * dropped), the report is the usual cited JSON envelope checked by the citation verifier, the method of
 * DeepAnalysis frames the report, and everything runs inside the app (only the model and the web are remote).
 */
class DeepResearchEngine(
    private val provider: LLMProvider,
    private val search: NativeTool,
    private val read: NativeTool,
    private val breadth: Int = 3,
    private val depth: Int = 2,
    private val pagesPerQuery: Int = 2,
    private val maxPageChars: Int = 8000,
    /** true when the first report is better backed than the revised one (ChatTurn::preferOriginal). */
    private val preferOriginal: ((String, String, List<ToolExecutionRecord>) -> Boolean)? = null,
    /** Off in the app: exam 24 showed the critic round stripping deep reports (judge 0.32-0.40). */
    private val critic: Boolean = false,
    /** Exa search with page text (owner's key); without a key the keyless search + page reads are used. */
    private val exa: ExaPages? = null
) {
    /** [stated]: the learning's own wording is in its quote; otherwise only the quote is evidence (C5, AUD-04). */
    data class Learning(val text: String, val sourceId: String, val url: String, val quote: String, val stated: Boolean = true)

    private val records = mutableListOf<ToolExecutionRecord>()
    private val learnings = mutableListOf<Learning>()
    private val visited = mutableSetOf<String>()
    private val modelCalls = AtomicInteger(0)
    private val ids = AtomicInteger(0)
    private val observationScope = UUID.randomUUID().toString()

    private fun observationId(recordId: String) = "deep:$observationScope:$recordId"

    /** null when nothing verifiable was found, so the caller can fall back to the normal agent loop. */
    suspend fun run(question: String, system: JSONArray): AgentAnswer? {
        research(question, question, breadth, depth)
        val found = synchronized(learnings) { learnings.toList() }
        if (found.isEmpty()) return null
        val messages = JSONArray(system.toString())
            .put(JSONObject().put("role", "user").put("content", DeepResearchPrompts.report(question, found)))
        val draft = complete(messages) ?: return null
        val kept = EnvelopeReplyGuard.finalize(provider, messages, question, draft)
        val all = synchronized(records) { records.toList() }
        val result = (if (critic) criticRound(messages, question, kept.text, all) else null) ?: kept.text
        return AgentAnswer(result, all, modelCalls.get() + kept.extraRounds)
    }

    /** The independent critic reviews the report once; a revision that is worse backed is discarded. */
    private suspend fun criticRound(messages: JSONArray, question: String, report: String,
                                    all: List<ToolExecutionRecord>): String? {
        val answer = runCatching { JSONObject(report).optString("answer") }.getOrDefault("")
        if (answer.isBlank()) return null
        modelCalls.incrementAndGet()
        val critique = DeepAnalysis.critique(provider, answer) ?: return null
        val revisedMessages = JSONArray(messages.toString())
            .put(JSONObject().put("role", "assistant").put("content", report))
            .put(JSONObject().put("role", "user").put("content", critique +
                "\nUse only the verified learnings above as evidence; drop any claim they do not support."))
        val revised = complete(revisedMessages) ?: return null
        val repaired = EnvelopeReplyGuard.finalize(provider, revisedMessages, question, revised).text
        if (runCatching { JSONObject(repaired).optString("answer") }.getOrDefault("").isBlank()) return null
        return if (preferOriginal?.invoke(report, repaired, all) == true) null else repaired
    }

    private suspend fun research(question: String, direction: String, width: Int, level: Int) {
        if (width < 1 || level < 1) return
        val known = synchronized(learnings) { learnings.map { it.text } }
        val queries = DeepResearchPrompts.parseQueries(complete(plainMessages(
            DeepResearchPrompts.queries(question, direction, width, known))), width)
        coroutineScope {
            queries.map { (query, goal) -> async { explore(question, query, goal, width, level) } }.awaitAll()
        }
    }

    private suspend fun explore(question: String, query: String, goal: String, width: Int, level: Int) {
        val pages = readTopResults(query)
        if (pages.isEmpty()) return
        val reply = complete(plainMessages(DeepResearchPrompts.extract(question, query, goal, pages, maxPageChars)))
        val (found, followUps) = DeepResearchPrompts.parseExtract(reply)
        val checker = SourceSupportChecker()
        val byId = pages.associateBy { it.sourceId }
        val verified = found.mapNotNull { l ->
            val page = byId[l.sourceId] ?: return@mapNotNull null
            val r = checker.checkLiteralQuote(l.sourceId, l.quote, mapOf(l.sourceId to page.text))
            if (r.status != "SUPPORTED") return@mapNotNull null
            val quote = r.quote ?: l.quote
            // A quote that exists is not a learning that is verified: a learning its own quote contradicts is dropped,
            // and one whose wording the quote does not contain is kept only as "the quote says…" (stated = false).
            if (ClaimEvidence.veto(l.text, listOf(quote), listOf(page.text), java.time.Year.now().value) != null) null
            else l.copy(url = page.url, quote = quote, stated = SemanticSupport.literallyStated(l.text, listOf(quote)))
        }
        synchronized(learnings) { learnings += verified }
        if (level > 1 && followUps.isNotEmpty() && verified.isNotEmpty()) {
            val next = "Previous goal: $goal\nFollow-up directions:\n" + followUps.joinToString("\n") { "- $it" }
            research(question, next, (width + 1) / 2, level - 1)
        } else if (level > 1 && verified.isEmpty()) {
            // C5.3 (AUD-04): nothing verifiable here: one narrower recovery in another direction, not the same again.
            research(question, "Nothing verifiable was found for: $goal (query: $query). Try a different angle: another " +
                "language (that of the country, institution or original document), the primary or official source, or " +
                "evidence against the expected answer.", 1, level - 1)
        }
    }

    /** [about]: the page's declared publisher, author, dates and language (C5.1), shown to the model beside the text. */
    data class Page(val sourceId: String, val url: String, val text: String, val about: String = "")

    private suspend fun readTopResults(query: String): List<Page> {
        exa?.takeIf { it.enabled }?.search(query, pagesPerQuery + 1)?.let { hits ->
            synchronized(records) { records += ToolExecutionRecord("deep-" + ids.incrementAndGet(), "web_search", true,
                JSONObject().put("query", query).put("source", "exa").put("results", hits.size).toString()) }
            val pages = hits.filter { synchronized(visited) { visited.add(it.url) } }.take(pagesPerQuery).mapNotNull { hit ->
                val out = exa.record(hit) ?: return@mapNotNull null
                val id = "deep-" + ids.incrementAndGet()
                synchronized(records) { records += ToolExecutionRecord(id, "read_web_page", true, out) }
                // Report Exa's already-retrieved extract only after record() returns a receipt.
                coroutineContext[LiveExecutionJournal]?.indexedWebExtract(observationId(id), out)
                Page(JSONObject(out).getString("sourceId"), hit.url, JSONObject(out).getString("text"))
            }
            if (pages.isNotEmpty()) return pages
        }
        val raw = tool(search, JSONObject().put("query", query.take(200))) ?: return emptyList()
        val urls = runCatching { JSONObject(raw).optJSONArray("results") ?: JSONArray() }.getOrDefault(JSONArray())
            .let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("url") } }
            .filter { it.startsWith("https://") }
            .filter { synchronized(visited) { visited.add(it) } }
            .take(pagesPerQuery)
        return urls.mapNotNull { url ->
            val out = tool(read, JSONObject().put("url", url)) ?: return@mapNotNull null
            val o = runCatching { JSONObject(out) }.getOrNull() ?: return@mapNotNull null
            val id = o.optString("sourceId")
            if (!o.optBoolean("success") || id.isBlank() || id == "null") null
            else Page(id, o.optString("url", url), o.optString("text"),
                o.optJSONObject("declared")?.let { m -> m.keys().asSequence().joinToString("; ") { "$it: ${m.optString(it)}" } }.orEmpty())
        }
    }

    private suspend fun tool(t: NativeTool, args: JSONObject): String? {
        val id = "deep-" + ids.incrementAndGet()
        val name = t.definition.name
        val key = observationId(id)
        val journal = coroutineContext[LiveExecutionJournal].takeIf { name == "read_web_page" }
        journal?.started(key, name)
        return try {
            val out = t.execute(args)
            // EAG-002: the same receipt rules as the chat engine; a returned failure is recorded as a failure.
            val record = ReturnedToolResult.record(id, name, out)
            synchronized(records) { records += record }
            journal?.finished(key, name, record.transportSuccess, out)   // transport flag; the journal classifies the receipt itself
            out
        } catch (e: CancellationException) {
            journal?.cancelled(key, name)
            throw e
        } catch (e: Exception) {
            val rawError = JSONObject().put("error", e.javaClass.simpleName).put("url", args.optString("url")).toString()
            synchronized(records) { records += ToolExecutionRecord(id, name, false, rawError) }
            journal?.finished(key, name, false, rawError)
            null
        }
    }

    private fun plainMessages(user: String): JSONArray = JSONArray()
        .put(JSONObject().put("role", "system").put("content", DeepResearchPrompts.SYSTEM))
        .put(JSONObject().put("role", "user").put("content", user))

    /** A failed planning or extraction call only loses that branch; the report call decides the answer. */
    private suspend fun complete(messages: JSONArray): String? = try {
        modelCalls.incrementAndGet()
        provider.complete(messages, JSONArray(), "none").content?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
