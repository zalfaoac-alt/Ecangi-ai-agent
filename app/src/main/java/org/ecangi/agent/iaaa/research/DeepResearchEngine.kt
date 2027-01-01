package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.EnvelopeReplyGuard
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.DeepAnalysis
import org.ecangi.agent.iaaa.progress.WorkWatch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * R2 deep research, ported from dzhng/deep-research (MIT licence, github.com/dzhng/deep-research):
 * generate search queries -> read the results -> extract learnings and follow-up questions -> recurse
 * with half the breadth until the depth is used -> write the report.
 * Eagle changes: every learning must carry a verbatim quote found in the page it cites (otherwise it is
 * dropped), the report is the usual cited JSON envelope checked by the citation verifier, the method of
 * DeepAnalysis frames the report, and everything runs inside the app (only the model and the web are remote).
 */
internal class DeepResearchEngine(
    private val provider: LLMProvider,
    search: NativeTool,
    read: NativeTool,
    private val breadth: Int = 3,
    private val depth: Int = 2,
    pagesPerQuery: Int = 2,
    maxPageChars: Int = 8000,
    /** true when the first report is better backed than the revised one (ChatTurn::preferOriginal). */
    private val preferOriginal: ((String, String, List<ToolExecutionRecord>) -> Boolean)? = null,
    /** Off in the app: exam 24 showed the critic round stripping deep reports (judge 0.32-0.40). */
    private val critic: Boolean = false,
    dispatch: (suspend (NativeToolCall) -> ToolExecutionRecord)? = null,
    private val maxToolCalls: Int = 48,
    private val arithmetic: NativeTool = org.ecangi.agent.iaaa.ArithmeticNativeTool(),
    observationScope: String = UUID.randomUUID().toString(),
    /** How many independent steps may be under way together; one keeps a strict order. */
    lanes: Int = 1,
    /** Who is told how the work goes, and where his orders come from. */
    private val watch: WorkWatch = WorkWatch.Silent
) {
    /** [stated]: the learning's own wording is in its quote; otherwise only the quote is evidence (C5, AUD-04). */
    data class Learning(val text: String, val sourceId: String, val url: String, val quote: String,
                        val stated: Boolean = true, val measurement: JSONObject? = null)

    private val limits = ResearchRounds.Limits(pagesPerQuery, maxPageChars, maxToolCalls, lanes)
    private val calls = ResearchCalls(provider, limits, dispatch, observationScope)
    private val rounds = ResearchRounds(calls, search, read, limits, watch)
    private var synthesized = false

    /** Production never turns a failed deep run into an unlabelled normal response. */
    internal suspend fun runAccepted(asked: String, lessons: String = ""): AgentAnswer {
        // Phase 12: the owner's lessons shape the final report's form too (they never relax the citation rules).
        val system = if (lessons.isBlank()) JSONArray() else JSONArray().put(JSONObject().put("role", "system")
            .put("content", OutboundPolicy.LESSONS_HEAD + " below to the final report where they do not conflict with " +
                "the citation and JSON rules:\n" + lessons))
        var report = run(asked, system)
        val question = rounds.steering.request(asked)
        var extraRounds = (report?.modelRounds ?: calls.modelCalls) - calls.modelCalls
        var review = assessResearchGoal(provider, question, report, synthesized, calls.providerFailure)
        var reviewCalls = review.calls
        val gaps = review.result.missing
        // One targeted continuation, within the existing tool budget and only after a known incomplete outcome.
        // Never restart an uncertain provider call or discard a better-backed initial report.
        if (gaps.isNotEmpty() && calls.providerFailure == null && calls.toolCalls < maxToolCalls &&
            !rounds.steering.finish) {
            val before = rounds.learnings.size
            rounds.research(question, "Explicit deliverables still missing: " + gaps.joinToString("; ") +
                ". Find new primary evidence for these exact goals; do not repeat the previous searches.",
                minOf(breadth, gaps.size), 1)
            if (rounds.learnings.size > before && calls.providerFailure == null) {
                val candidate = synthesize(question, system)
                extraRounds += (candidate?.modelRounds ?: calls.modelCalls) - calls.modelCalls
                val nextReview = assessResearchGoal(provider, question, candidate, synthesized, calls.providerFailure)
                reviewCalls += nextReview.calls
                if (candidate != null && nextReview.result.improves(review.result)) {
                    report = candidate
                    review = nextReview
                }
            }
        }
        val lang = org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)
        val all = calls.records.toList()
        val evidence = DeepResearchGate.assess(all).also { it.lang = lang; it.goalAssessment = review.result }
        if (report == null) DeepResearchText.rethrowIfBlocked(calls.providerFailure, evidence.distinctPages)
        return (report ?: AgentAnswer(JSONObject().put("mode", "chat").put("answer",
            DeepResearchText.ending(DeepResearchText.cause(all), lang))
            .put("citations", JSONArray()).toString(), all, calls.modelCalls))
            .copy(toolResults = all, researchEvidence = evidence,
                modelRounds = calls.modelCalls + extraRounds + reviewCalls)
    }

    /** Legacy read-only harness API; the production orchestrator uses runAccepted. */
    suspend fun run(question: String, system: JSONArray): AgentAnswer? {
        rounds.research(question, question, breadth, depth)
        // An order given while the last pages were read is followed before anything is written.
        var late = if (calls.refused) emptyList() else rounds.steering.look()
        while (late.isNotEmpty() && !rounds.steering.finish && !calls.refused && calls.toolCalls < maxToolCalls) {
            rounds.research(rounds.steering.request(question), "The owner now asks for this: " + late.joinToString("; "), breadth, 1)
            late = rounds.steering.look()
        }
        return synthesize(rounds.steering.request(question), system)
    }

    private suspend fun synthesize(question: String, system: JSONArray): AgentAnswer? {
        synthesized = false
        val found = rounds.learnings.toList()
        if (found.isEmpty()) return null
        if (calls.refused) return observedOnly(question, found)
        watch.writing()
        val changes = ResearchMeasurements.changes(rounds.measurements) { calls.tool(arithmetic, it) }
        val conflicts = ResearchMeasurements.conflicts(rounds.measurements)
        if (conflicts.isNotEmpty()) return AgentAnswer(ResearchMeasurements.unresolved(
            conflicts, changes, org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)),
            calls.records.toList(), calls.modelCalls)
        val report = DeepResearchPrompts.report(question, found) + changes.joinToString("\n", prefix = "\nComputed changes from tool receipts only:\n") {
            "${it.row.scope} (${it.row.unit}), ${it.base.period} to ${it.row.period}: ${it.percent}% (${it.base.sourceId}, ${it.row.sourceId})"
        } + "\nNever claim the search is complete; the app determines that from execution evidence."
        val messages = JSONArray(system.toString()).put(JSONObject().put("role", "user").put("content", report))
        // Recover once from an acknowledged empty response, never a provider exception or uncertain outcome.
        val initialDraft = calls.complete(messages)
        val draft = (initialDraft ?: if (calls.providerFailure == null) calls.complete(messages) else null)
            ?: return observedOnly(question, found)
        val kept = EnvelopeReplyGuard.finalize(provider, messages, question, draft)
        val all = calls.records.toList()
        val result = (if (critic) criticRound(messages, question, kept.text, all) else null) ?: kept.text
        synthesized = true
        return AgentAnswer(result, all, calls.modelCalls + kept.extraRounds)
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
            .put("citations", citations).toString(), calls.records.toList(), calls.modelCalls)
    }

    /** The independent critic reviews the report once; a revision that is worse backed is discarded. */
    private suspend fun criticRound(messages: JSONArray, question: String, report: String,
                                    all: List<ToolExecutionRecord>): String? {
        val answer = runCatching { JSONObject(report).optString("answer") }.getOrDefault("")
        if (answer.isBlank()) return null
        calls.countModelCall()
        val critique = DeepAnalysis.critique(provider, answer) ?: return null
        val revisedMessages = JSONArray(messages.toString())
            .put(JSONObject().put("role", "assistant").put("content", report))
            .put(JSONObject().put("role", "user").put("content", critique +
                "\nUse only the verified learnings above as evidence; drop any claim they do not support."))
        val revised = calls.complete(revisedMessages) ?: return null
        val repaired = EnvelopeReplyGuard.finalize(provider, revisedMessages, question, revised).text
        if (runCatching { JSONObject(repaired).optString("answer") }.getOrDefault("").isBlank()) return null
        return if (preferOriginal?.invoke(report, repaired, all) == true) null else repaired
    }

    /** [about]: the page's declared publisher, author, dates and language (C5.1), shown to the model beside the text. */
    data class Page(val sourceId: String, val url: String, val text: String, val about: String = "", val publisher: String = "")
}
