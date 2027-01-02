package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.EnvelopeReplyGuard
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.EvidenceReader
import org.ecangi.agent.iaaa.cite.FreeAnswer
import org.ecangi.agent.iaaa.progress.WorkWatch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Deep research, begun from dzhng/deep-research (MIT licence, github.com/dzhng/deep-research): plan the parts of the
 * request, search, read whole pages, extract learnings, judge what is still open, go on until nothing is, then write.
 * Eagle's own rules: every learning must carry a verbatim quote found in the page it cites (otherwise it is dropped),
 * the report is free text whose page numbers the app turns into checked citations, and everything runs inside the app
 * (only the model and the web are remote). How far it goes is decided by the request, not by a number here.
 */
internal class DeepResearchEngine(
    private val provider: LLMProvider,
    search: NativeTool,
    read: NativeTool,
    dispatch: (suspend (NativeToolCall) -> ToolExecutionRecord)? = null,
    private val maxToolCalls: Int = Int.MAX_VALUE,
    private val arithmetic: NativeTool = org.ecangi.agent.iaaa.ArithmeticNativeTool(),
    observationScope: String = UUID.randomUUID().toString(),
    /** How many independent steps may be under way together; one keeps a strict order. */
    lanes: Int = 1,
    /** Who is told how the work goes, and where his orders come from. */
    private val watch: WorkWatch = WorkWatch.Silent,
    /** What Eagle's own library already holds on a question, with dates and addresses; empty when nothing. */
    private val library: suspend (String) -> String = { "" }
) {
    /**
     * [stated]: the learning's own wording is in its quote; otherwise only the quote is evidence (C5, AUD-04).
     * [part]: the number of the open part it was found for; [around]: the lines of the page around the quote.
     */
    data class Learning(val text: String, val sourceId: String, val url: String, val quote: String,
                        val stated: Boolean = true, val measurement: JSONObject? = null, val part: Int = 0,
                        val around: String = "", val about: String = "", val unread: String = "")

    private val limits = ResearchRounds.Limits(maxToolCalls, lanes)
    private val calls = ResearchCalls(provider, limits, dispatch, observationScope)
    private val rounds = ResearchRounds(calls, search, read, limits, watch)
    private var earlier = ""
    private var synthesized = false

    /** Production never turns a failed deep run into an unlabelled normal response. */
    internal suspend fun runAccepted(asked: String, lessons: String = ""): AgentAnswer {
        // Phase 12: the owner's lessons shape the final report's form too (they never relax the citation rules).
        val system = if (lessons.isBlank()) JSONArray() else JSONArray().put(JSONObject().put("role", "system")
            .put("content", OutboundPolicy.LESSONS_HEAD +
                " below to the final report where they do not conflict with " +
                "the citation and JSON rules:\n" + lessons))
        var report = run(asked, system)
        val question = rounds.steering.request(asked)
        var extraRounds = (report?.modelRounds ?: calls.modelCalls) - calls.modelCalls
        var review = assessResearchGoal(provider, question, report, synthesized, calls.providerFailure)
        var reviewCalls = review.calls
        // The report is compared with his own words. What it still lacks is looked for, as long as that closes gaps; an
        // uncertain provider call is never restarted and a better-backed report never discarded.
        var gaps = review.result.missing
        while (gaps.isNotEmpty() && calls.providerFailure == null && calls.toolCalls < maxToolCalls &&
            !rounds.steering.finish) {
            val before = rounds.plan.parts.sumOf { it.found.size }
            rounds.more(question, gaps.map { "Still missing from the report: $it" })
            if (rounds.plan.parts.sumOf { it.found.size } == before || calls.providerFailure != null) break
            val candidate = synthesize(question, system)
            extraRounds += (candidate?.modelRounds ?: calls.modelCalls) - calls.modelCalls
            val nextReview = assessResearchGoal(provider, question, candidate, synthesized, calls.providerFailure)
            reviewCalls += nextReview.calls
            if (candidate == null || !nextReview.result.improves(review.result)) break
            report = candidate
            review = nextReview
            gaps = review.result.missing
        }
        val lang = org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)
        val all = calls.records.toList()
        val evidence = DeepResearchGate.assess(all).also {
            it.lang = lang; it.goalAssessment = review.result
            // Parts are answered in a report, or not at all.
            if (synthesized) it.plan = rounds.plan.short.filter { p -> p.own }.partition { p -> p.unsure }.let {
                (unsure, short) ->
                // The reading of the finished report against his own words, passage by passage, is a judgement too.
                val open = if (review.result.status == ResearchGoalAssessment.Status.ASSESSED) emptyList() else unsure
                DeepResearchGate.Coverage(rounds.plan.parts.size, short.map { p -> p.ask }, open.map { p -> p.ask }) }
            it.partlyRead = rounds.learnings.filter { l -> l.unread.isNotEmpty() }.map { l -> hostOf(l.url) }.distinct()
        }
        if (report == null) DeepResearchText.rethrowIfBlocked(calls.providerFailure, evidence.distinctPages)
        return (report ?: AgentAnswer(JSONObject().put("mode", "chat").put("answer",
            DeepResearchText.ending(DeepResearchText.cause(all), lang))
            .put("citations", JSONArray()).toString(), all, calls.modelCalls))
            .copy(toolResults = all, researchEvidence = evidence,
                modelRounds = calls.modelCalls + extraRounds + reviewCalls)
    }

    /** Legacy read-only harness API; the production orchestrator uses runAccepted. */
    suspend fun run(question: String, system: JSONArray): AgentAnswer? {
        earlier = library(question)
        rounds.research(question, earlier)
        // An order given while the last pages were read is followed before anything is written.
        if (!calls.refused && !rounds.steering.finish) rounds.more(question, emptyList())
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
        // Only the pages something was taken from have a number: the writer sees no others.
        val sources = found.map { it.sourceId }.toSet()
        val read = calls.records.filter { DeepResearchGate.page(it)?.optString("sourceId") in sources }
        val numbers = FreeAnswer.pages(read)
        val report = DeepResearchPrompts.report(question, found, rounds.plan, earlier) {
            numbers.indexOf(it.sourceId) + 1 } +
            changes.joinToString("\n", prefix = "\nComputed changes from tool receipts only:\n") {
            "${it.row.scope} (${it.row.unit}), ${it.base.period} to ${it.row.period}: ${it.percent}% (${it.base.sourceId}, ${it.row.sourceId})"
        } + ResearchMeasurements.told(conflicts) +
            "\nNever claim the search is complete; the app determines that from execution evidence."
        val messages = JSONArray(system.toString()).put(JSONObject().put("role", "user").put("content", report))
        // Recover once from an acknowledged empty response, never a provider exception or uncertain outcome.
        val initialDraft = calls.complete(messages)
        val draft = (initialDraft ?: if (calls.providerFailure == null) calls.complete(messages) else null)
            ?: return observedOnly(question, found)
        val settled = EvidenceReader.settled(provider, draft, read)
        val kept = EnvelopeReplyGuard.finalize(provider, messages, question,
            EnvelopeReplyGuard.Draft(settled, records = read))
        synthesized = true
        val lang = org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)
        return AgentAnswer(ResearchMeasurements.withBothSides(kept.text, conflicts, changes, lang),
            calls.records.toList(),
            calls.modelCalls + kept.extraRounds)
    }

    private fun observedOnly(question: String, found: List<Learning>): AgentAnswer {
        val heading = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
            "ar" -> "تعذّرت صياغة الخلاصة؛ هذه اقتباسات تحقّقنا من وجودها في الصفحات المقروءة."
            "fr" -> "La synthèse est indisponible ; voici les citations retrouvées dans les pages lues."
            else -> "A synthesis was unavailable. These quotes were found in the pages read."
        }
        val citations = JSONArray()
        val quotes = found.distinctBy { it.sourceId to it.quote }.take(MOST_QUOTES).map { item ->
            val n = citations.length() + 1
            citations.put(JSONObject().put("n", n).put("sourceId", item.sourceId).put("quote", item.quote))
            "«${item.quote}» [$n]"
        }
        return AgentAnswer(JSONObject().put("mode", "research").put(
            "answer", (listOf(heading) + quotes).joinToString("\n"))
            .put("citations", citations).toString(), calls.records.toList(), calls.modelCalls)
    }

    /**
     * [unread]: what of the page could not be read, empty when all of it was. [about]: the page's declared publisher,
     * author, dates and language (C5.1), shown to the model beside the text.
     */
    data class Page(val sourceId: String, val url: String, val text: String, val about: String = "",
        val publisher: String = "",
                    val unread: String = "")

    /** The app's own form knows three-digit numbers. */
    private companion object { const val MOST_QUOTES = 999 }
}
