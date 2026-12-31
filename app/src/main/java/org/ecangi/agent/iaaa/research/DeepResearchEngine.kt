package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.EnvelopeReplyGuard
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import kotlinx.coroutines.ensureActive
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
    private val dispatch: (suspend (NativeToolCall) -> ToolExecutionRecord)? = null,
    private val maxToolCalls: Int = 48,
    private val arithmetic: NativeTool = org.ecangi.agent.iaaa.ArithmeticNativeTool(),
    private val observationScope: String = UUID.randomUUID().toString()
) {
    /** [stated]: the learning's own wording is in its quote; otherwise only the quote is evidence (C5, AUD-04). */
    data class Learning(val text: String, val sourceId: String, val url: String, val quote: String,
                        val stated: Boolean = true, val measurement: JSONObject? = null)

    private val records = mutableListOf<ToolExecutionRecord>()
    private val learnings = mutableListOf<Learning>()
    private val measurements = mutableListOf<ResearchMeasurements.Row>()
    private val visited = mutableSetOf<String>()
    private val searched = mutableSetOf<String>()
    private val modelCalls = AtomicInteger(0)
    private val ids = AtomicInteger(0)
    private var providerFailure: Exception? = null
    private var synthesized = false

    /** Production never turns a failed deep run into an unlabelled normal response. */
    internal suspend fun runAccepted(question: String, lessons: String = ""): AgentAnswer {
        // Phase 12: the owner's lessons shape the final report's form too (they never relax the citation rules).
        val system = if (lessons.isBlank()) JSONArray() else JSONArray().put(JSONObject().put("role", "system")
            .put("content", OutboundPolicy.LESSONS_HEAD + " below to the final report where they do not conflict with " +
                "the citation and JSON rules:\n" + lessons))
        var report = run(question, system)
        var extraRounds = (report?.modelRounds ?: modelCalls.get()) - modelCalls.get()
        var review = assessResearchGoal(provider, question, report, synthesized, providerFailure)
        var reviewCalls = review.calls
        val gaps = review.result.missing
        // One targeted continuation, within the existing tool budget and only after a known incomplete outcome.
        // Never restart an uncertain provider call or discard a better-backed initial report.
        if (gaps.isNotEmpty() && providerFailure == null && ids.get() < maxToolCalls) {
            val before = learnings.size
            research(question, "Explicit deliverables still missing: " + gaps.joinToString("; ") +
                ". Find new primary evidence for these exact goals; do not repeat the previous searches.",
                minOf(breadth, gaps.size), 1)
            if (learnings.size > before && providerFailure == null) {
                val candidate = synthesize(question, system)
                extraRounds += (candidate?.modelRounds ?: modelCalls.get()) - modelCalls.get()
                val nextReview = assessResearchGoal(provider, question, candidate, synthesized, providerFailure)
                reviewCalls += nextReview.calls
                if (candidate != null && nextReview.result.improves(review.result)) {
                    report = candidate
                    review = nextReview
                }
            }
        }
        val lang = org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)
        val all = records.toList()
        val evidence = DeepResearchGate.assess(all).also { it.lang = lang; it.goalAssessment = review.result }
        if (report == null) DeepResearchText.rethrowIfBlocked(providerFailure, evidence.distinctPages)
        return (report ?: AgentAnswer(JSONObject().put("mode", "chat").put("answer",
            DeepResearchText.ending(DeepResearchText.cause(all), lang))
            .put("citations", JSONArray()).toString(), all, modelCalls.get()))
            .copy(toolResults = all, researchEvidence = evidence,
                modelRounds = modelCalls.get() + extraRounds + reviewCalls)
    }

    /** Legacy read-only harness API; the production orchestrator uses runAccepted. */
    suspend fun run(question: String, system: JSONArray): AgentAnswer? {
        research(question, question, breadth, depth)
        return synthesize(question, system)
    }

    private suspend fun synthesize(question: String, system: JSONArray): AgentAnswer? {
        synthesized = false
        val found = synchronized(learnings) { learnings.toList() }
        if (found.isEmpty()) return null
        if (providerFailure is org.ecangi.agent.iaaa.ProviderFailure.Unavailable) return observedOnly(question, found)
        val changes = ResearchMeasurements.changes(measurements) { tool(arithmetic, it) }
        val conflicts = ResearchMeasurements.conflicts(measurements)
        if (conflicts.isNotEmpty()) return AgentAnswer(ResearchMeasurements.unresolved(
            conflicts, changes, org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)), records.toList(), modelCalls.get())
        val report = DeepResearchPrompts.report(question, found) + changes.joinToString("\n", prefix = "\nComputed changes from tool receipts only:\n") {
            "${it.row.scope} (${it.row.unit}), ${it.base.period} to ${it.row.period}: ${it.percent}% (${it.base.sourceId}, ${it.row.sourceId})"
        } + "\nNever claim the search is complete; the app determines that from execution evidence."
        val messages = JSONArray(system.toString()).put(JSONObject().put("role", "user").put("content", report))
        // Recover once from an acknowledged empty response, never a provider exception or uncertain outcome.
        val initialDraft = complete(messages)
        val draft = (initialDraft ?: if (providerFailure == null) complete(messages) else null)
            ?: return observedOnly(question, found)
        val kept = EnvelopeReplyGuard.finalize(provider, messages, question, draft)
        val all = synchronized(records) { records.toList() }
        val result = (if (critic) criticRound(messages, question, kept.text, all) else null) ?: kept.text
        synthesized = true
        return AgentAnswer(result, all, modelCalls.get() + kept.extraRounds)
    }

    private fun observedOnly(question: String, found: List<Learning>): AgentAnswer {
        val heading = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
            "ar" -> "تعذّرت صياغة الخلاصة؛ هذه اقتباسات تحقّقنا من وجودها في الصفحات المقروءة."
            "fr" -> "La synthèse est indisponible ; voici les citations retrouvées dans les pages lues."
            else -> "A synthesis was unavailable. These quotes were found in the pages read."
        }
        val citations = JSONArray()
        val quotes = found.distinctBy { it.sourceId to it.quote }.take(8).map { item ->
            val n = citations.length() + 1
            citations.put(JSONObject().put("n", n).put("sourceId", item.sourceId).put("quote", item.quote))
            "«${item.quote}» [$n]"
        }
        return AgentAnswer(JSONObject().put("mode", "research").put("answer", (listOf(heading) + quotes).joinToString("\n"))
            .put("citations", citations).toString(), records.toList(), modelCalls.get())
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
        if (providerFailure is org.ecangi.agent.iaaa.ProviderFailure.Unavailable) return
        if (width < 1 || level < 1 || ids.get() >= maxToolCalls) return
        val known = synchronized(learnings) { learnings.map { it.text } }
        val queries = DeepResearchPrompts.typedQueries(complete(plainMessages(
            DeepResearchPrompts.queries(question, direction, width, known))), width)
        for (query in queries.sortedByDescending { it.counter }) {
            if (ids.get() >= maxToolCalls || providerFailure is org.ecangi.agent.iaaa.ProviderFailure.Unavailable) break
            if (searched.add(query.text.lowercase(java.util.Locale.ROOT))) explore(question, query, width, level)
        }
    }

    private suspend fun explore(question: String, plan: DeepResearchPrompts.Query, width: Int, level: Int) {
        val query = plan.text; val goal = plan.goal
        val pages = readTopResults(plan)
        val reply = if (pages.isEmpty()) null else
            complete(plainMessages(DeepResearchPrompts.extract(question, query, goal, pages, maxPageChars)))
        val (found, followUps) = DeepResearchPrompts.parseExtract(reply)
        val checker = SourceSupportChecker()
        val byId = pages.associateBy { it.sourceId }
        val verified = found.mapNotNull { l ->
            val page = byId[l.sourceId] ?: return@mapNotNull null
            val r = checker.checkLiteralQuote(l.sourceId, l.quote, mapOf(l.sourceId to page.text))
            if (r.status != "SUPPORTED") return@mapNotNull null
            val context = checker.sentenceContext(page.text, l.quote)?.takeIf { it.complete } ?: return@mapNotNull null
            val quote = context.text
            ResearchMeasurements.measured(l.measurement, page, quote)?.let { measurements += it }
            // A quote that exists is not a learning that is verified: a learning its own quote contradicts is dropped,
            // and one whose wording the quote does not contain is kept only as "the quote says…" (stated = false).
            if (ClaimEvidence.veto(l.text, listOf(quote), listOf(page.text), java.time.Year.now().value) != null) null
            else l.copy(url = page.url, quote = quote, stated = SemanticSupport.literallyStated(l.text, listOf(quote)))
        }
        synchronized(learnings) { learnings += verified }
        if (level > 1 && followUps.isNotEmpty() && verified.isNotEmpty()) {
            val next = "Previous goal: $goal\nFollow-up directions:\n" + followUps.joinToString("\n") { "- $it" }
            research(question, next, (width + 1) / 2, level - 1)
        } else if (level > 1 && verified.isEmpty() && ids.get() < maxToolCalls &&
            providerFailure !is org.ecangi.agent.iaaa.ProviderFailure.Unavailable) {
            // Recover both unreadable pages and empty extraction within the existing depth and budget.
            research(question, "Nothing verifiable was found for: $goal (query: $query). Try a different angle: another " +
                "language (that of the country, institution or original document), the primary or official source, or " +
                "evidence against the expected answer.", 1, level - 1)
        }
    }

    /** [about]: the page's declared publisher, author, dates and language (C5.1), shown to the model beside the text. */
    data class Page(val sourceId: String, val url: String, val text: String, val about: String = "", val publisher: String = "")

    private suspend fun readTopResults(query: DeepResearchPrompts.Query): List<Page> {
        val args = JSONObject().put("query", query.text)
        if (query.counter) args.put("purpose", "counter")
        val hits = tool(search, args)?.let(DeepResearchGate::receipt)?.optJSONArray("results") ?: return emptyList()
        val urls = (0 until hits.length()).mapNotNull { hits.optJSONObject(it)?.optString("url") }
            .filter { it.startsWith("https://") }
        val pages = mutableListOf<Page>()
        var attempted = 0
        val maxAttempts = minOf(maxToolCalls.toLong(), pagesPerQuery.toLong() * 2L).toInt()
        for (url in urls) {
            if (pages.size >= pagesPerQuery || attempted >= maxAttempts || ids.get() >= maxToolCalls) break
            val key = DeepResearchGate.urlKey(url) ?: continue
            if (!visited.add(key)) continue
            attempted++
            val o = tool(read, JSONObject().put("url", url))?.let(DeepResearchGate::page) ?: continue
            pages += Page(o.getString("sourceId"), o.getString("url"), o.getString("text"),
                o.optJSONObject("declared")?.let { m -> m.keys().asSequence().joinToString("; ") { "$it: ${m.optString(it)}" } }.orEmpty(),
                o.optJSONObject("declared")?.optString("publisher").orEmpty())
        }
        return pages
    }

    private suspend fun tool(t: NativeTool, args: JSONObject): ToolExecutionRecord? {
        coroutineContext.ensureActive()
        if (ids.get() >= maxToolCalls) return null
        val id = "deep:$observationScope:${ids.incrementAndGet()}"
        val name = t.definition.name
        val call = NativeToolCall(id, name, args.toString())
        val journal = coroutineContext[LiveExecutionJournal]
        if (dispatch == null) journal?.started(id, name)
        val record = try { dispatch?.invoke(call) ?: ReturnedToolResult.record(call, t.execute(args)) }
        catch (e: CancellationException) {
            if (dispatch == null) journal?.cancelled(id, name)
            throw e
        } catch (e: Exception) {
            ToolExecutionRecord(id, name, false, JSONObject().put("error", e.javaClass.simpleName)
                .put("url", args.optString("url")).toString())
        }
        records += record
        if (dispatch == null) journal?.finished(id, name, record.transportSuccess, record.output)
        return record
    }

    /** A failed planning or extraction call only loses that branch; the report call decides the answer. */
    private suspend fun complete(messages: JSONArray): String? =
        if (providerFailure is org.ecangi.agent.iaaa.ProviderFailure.Unavailable) null else try {
        modelCalls.incrementAndGet()
        val reply = provider.ask(messages)
        // Acknowledged later responses clear only transient attempt state; earlier failure receipts remain.
        providerFailure = null
        reply.content?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        providerFailure = e
        records += ToolExecutionRecord("deep-provider:$observationScope:${modelCalls.get()}", "deep_research_provider", false,
            JSONObject().put("error", e.javaClass.simpleName).toString())
        null
    }
}

private fun plainMessages(user: String): JSONArray = JSONArray()
    .put(JSONObject().put("role", "system").put("content", DeepResearchPrompts.SYSTEM))
    .put(JSONObject().put("role", "user").put("content", user))
