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
import org.ecangi.agent.iaaa.cite.DeepAnalysis
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.completePlainTextOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.ecangi.agent.cleanv2.TemporaryChat
import kotlin.coroutines.coroutineContext
import java.util.concurrent.atomic.AtomicInteger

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
    private val exa: ExaPages? = null,
    private val checkpoint: ResearchCheckpoint? = null
) {
    data class Learning(val text: String, val sourceId: String, val url: String, val quote: String)

    private val records = mutableListOf<ToolExecutionRecord>()
    private val learnings = mutableListOf<Learning>()
    private val visited = mutableSetOf<String>()
    private val modelCalls = AtomicInteger(0)
    private val ids = AtomicInteger(0)

    private var progress: ResearchProgress? = null

    /** True after a bounded persistent attempt cannot finish; don't silently restart via another web path. */
    var resumePending: Boolean = false
        private set

    suspend fun run(question: String, system: JSONArray): AgentAnswer? {
        val disk = if (coroutineContext[TemporaryChat.Key] == null) checkpoint else null
        if (disk == null) {
            research(question, question, breadth, depth)
            return report(question, system)
        }
        return disk.locked {
            resumePending = true
            try {
                val binding = ResearchCheckpoint.digest(JSONArray(listOf(question, breadth, depth, pagesPerQuery, maxPageChars, critic)).toString())
                val state = ResearchProgress(it, binding, ResearchProgress.Work("", null, breadth, depth))
                progress = state
                state.completedReport()?.let { return@locked it }  // history may not have committed before a restart
                records.clear(); records.addAll(state.records)
                learnings.clear(); learnings.addAll(state.findings)
                visited.clear(); visited.addAll(state.visited)
                ids.set(state.records.maxOfOrNull { it.id.removePrefix("deep-").toIntOrNull() ?: 0 } ?: 0)
                modelCalls.set(state.modelUsed)
                if (!resumeResearch(question, state)) return@locked null
                val answer = report(question, system)
                if (answer != null) state.finish(answer)
                else if (state.findings.isEmpty()) {
                    it.clear()
                    resumePending = false
                }
                answer
            } catch (_: ResearchProgress.LimitReached) { null }
              catch (_: ResearchCheckpoint.Unavailable) { null }
              catch (_: ResearchCheckpoint.SlotInUse) { null }
            finally { progress = null }
        }
    }

    private suspend fun resumeResearch(question: String, state: ResearchProgress): Boolean {
        while (state.queue.isNotEmpty()) {
            val work = state.queue.first()
            val follow = if (work.goal == null) {
                val direction = work.text.ifEmpty { question }
                val reply = complete(plainMessages(DeepResearchPrompts.queries(question, direction, work.width, learnings.map { it.text })))
                    ?: return false
                DeepResearchPrompts.parseQueries(reply, work.width).map { (query, goal) ->
                    ResearchProgress.Work(query, goal.take(500), work.width, work.level)
                }
            } else {
                val pages = state.pages ?: readTopResults(work.text).also {
                    state.pages = it
                    capture(state)
                    state.save() // A retry of extraction does not repeat completed web reads.
                }
                if (pages.isEmpty()) emptyList() else {
                    val reply = complete(plainMessages(DeepResearchPrompts.extract(question, work.text, work.goal, pages, maxPageChars)))
                        ?: return false
                    val (found, next) = verified(reply, pages)
                    learnings += found
                    if (work.level > 1 && next.isNotEmpty()) listOf(ResearchProgress.Work(
                        nextDirection(work.goal, next).take(6000), null, (work.width + 1) / 2, work.level - 1
                    )) else emptyList()
                }
            }
            state.queue.removeAt(0)
            state.queue.addAll(0, follow)
            state.pages = null
            capture(state)
            state.save()
        }
        return true
    }

    private fun capture(state: ResearchProgress) {
        state.records = records.toList()
        state.visited = visited.toSet()
        if (learnings.size > ResearchProgress.MAX_FINDINGS) {
            learnings.subList(ResearchProgress.MAX_FINDINGS, learnings.size).clear()
        }
        state.findings = learnings.toList()
    }

    private val reportingProvider = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): org.ecangi.agent.iaaa.ModelTurn {
            progress?.debit(model = true)
            return provider.complete(messages, tools, toolChoice)
        }
    }

    /** null when there is no verified evidence or no complete report; never publishes a partial envelope. */
    private suspend fun report(question: String, system: JSONArray): AgentAnswer? {
        val found = synchronized(learnings) { learnings.toList() }
        if (found.isEmpty()) return null
        val messages = JSONArray(system.toString())
            .put(JSONObject().put("role", "user").put("content", DeepResearchPrompts.report(question, found)))
        val draft = complete(messages) ?: return null
        val kept = EnvelopeReplyGuard.finalize(reportingProvider, messages, question, draft)
        if (AnswerEnvelopeParser.parse(kept.text) !is AnswerEnvelopeParser.Parsed.Ok) return null
        val all = synchronized(records) { records.toList() }
        val result = (if (critic) criticRound(messages, question, kept.text, all) else null) ?: kept.text
        return AgentAnswer(result, all, progress?.modelUsed ?: (modelCalls.get() + kept.extraRounds))
    }

    /** The independent critic reviews the report once; a revision that is worse backed is discarded. */
    private suspend fun criticRound(messages: JSONArray, question: String, report: String,
                                    all: List<ToolExecutionRecord>): String? {
        val answer = runCatching { JSONObject(report).optString("answer") }.getOrDefault("")
        if (answer.isBlank()) return null
        modelCalls.incrementAndGet()
        val critique = DeepAnalysis.critique(reportingProvider, answer) ?: return null
        val revisedMessages = JSONArray(messages.toString())
            .put(JSONObject().put("role", "assistant").put("content", report))
            .put(JSONObject().put("role", "user").put("content", critique +
                "\nUse only the verified learnings above as evidence; drop any claim they do not support."))
        val revised = complete(revisedMessages) ?: return null
        val repaired = EnvelopeReplyGuard.finalize(reportingProvider, revisedMessages, question, revised).text
        if (AnswerEnvelopeParser.parse(repaired) !is AnswerEnvelopeParser.Parsed.Ok) return null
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
        val (found, followUps) = verified(reply, pages)
        synchronized(learnings) { learnings += found }
        if (level > 1 && followUps.isNotEmpty()) {
            research(question, nextDirection(goal, followUps), (width + 1) / 2, level - 1)
        }
    }

    private fun nextDirection(goal: String, followUps: List<String>) =
        "Previous goal: $goal\nFollow-up directions:\n" + followUps.joinToString("\n") { "- $it" }

    private fun verified(reply: String?, pages: List<Page>): Pair<List<Learning>, List<String>> {
        val (found, followUps) = DeepResearchPrompts.parseExtract(reply)
        val checker = SourceSupportChecker()
        val byId = pages.associateBy { it.sourceId }
        val verified = found.mapNotNull { l ->
            val page = byId[l.sourceId] ?: return@mapNotNull null
            val r = checker.checkLiteralQuote(l.sourceId, l.quote, mapOf(l.sourceId to page.text))
            if (r.status == "SUPPORTED") l.copy(url = page.url, quote = r.quote ?: l.quote) else null
        }
        return verified to followUps
    }

    data class Page(val sourceId: String, val url: String, val text: String)

    private suspend fun readTopResults(query: String): List<Page> {
        exa?.takeIf { it.enabled }?.let { progress?.debit(model = false); it.search(query, pagesPerQuery + 1) }?.let { hits ->
            synchronized(records) { records += ToolExecutionRecord("deep-" + ids.incrementAndGet(), "web_search", true,
                JSONObject().put("query", query).put("source", "exa").put("results", hits.size).toString()) }
            val pages = hits.asSequence().filter { synchronized(visited) { visited.add(it.url) } }.take(pagesPerQuery).mapNotNull { hit ->
                val out = exa.record(hit) ?: return@mapNotNull null
                synchronized(records) { records += ToolExecutionRecord("deep-" + ids.incrementAndGet(), "read_web_page", true, out) }
                Page(JSONObject(out).getString("sourceId"), hit.url, JSONObject(out).getString("text"))
            }.toList()
            if (pages.isNotEmpty()) return pages
        }
        val raw = tool(search, JSONObject().put("query", query.take(200))) ?: return emptyList()
        val urls = runCatching { JSONObject(raw).optJSONArray("results") ?: JSONArray() }.getOrDefault(JSONArray())
            .let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("url") } }
            .asSequence().filter { it.startsWith("https://") }
            .filter { synchronized(visited) { visited.add(it) } }
            .take(pagesPerQuery).toList()
        return urls.mapNotNull { url ->
            val out = tool(read, JSONObject().put("url", url)) ?: return@mapNotNull null
            val o = runCatching { JSONObject(out) }.getOrNull() ?: return@mapNotNull null
            val id = o.optString("sourceId")
            if (!o.optBoolean("success") || id.isBlank() || id == "null") null
            else Page(id, o.optString("url", url), o.optString("text"))
        }
    }

    private suspend fun tool(t: NativeTool, args: JSONObject): String? {
        progress?.debit(model = false)
        val id = "deep-" + ids.incrementAndGet()
        return try {
            val out = t.execute(args)
            synchronized(records) { records += ToolExecutionRecord(id, t.definition.name, true, out) }
            out
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            synchronized(records) {
                records += ToolExecutionRecord(id, t.definition.name, false,
                    JSONObject().put("error", e.javaClass.simpleName).put("url", args.optString("url")).toString())
            }
            null
        }
    }

    private fun plainMessages(user: String): JSONArray = JSONArray()
        .put(JSONObject().put("role", "system").put("content", DeepResearchPrompts.SYSTEM))
        .put(JSONObject().put("role", "user").put("content", user))

    /** A failed planning or extraction call only loses that branch; the report call decides the answer. */
    private suspend fun complete(messages: JSONArray): String? {
        progress?.debit(model = true)
        modelCalls.incrementAndGet()
        return try { provider.complete(messages, JSONArray(), "none").completePlainTextOrNull() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
}
