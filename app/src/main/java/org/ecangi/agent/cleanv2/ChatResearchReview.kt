package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.ChatAnswerAssembler
import org.ecangi.agent.iaaa.cite.AnswerVerification.assemble
import org.ecangi.agent.iaaa.cite.ChatPrompts.SAME_FORM
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.mind.CompletionJudge
import org.ecangi.agent.iaaa.mind.FromMemory
import org.ecangi.agent.iaaa.mind.OwnerRequest
import org.ecangi.agent.iaaa.mind.WhatIsLeft
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/** Evidence review and revision policy; the turn retains ownership of dispatch and memory permits. */
internal object ChatResearchReview {
    /** Detect missing evidence even if a direct factual request did not reach the search tools. */
    internal fun observedResearchShare(answer: AgentAnswer, question: String, hasAttachment: Boolean = false): Double? {
        // Owner's health report, Dec 11 2026: instructions and agenda questions were logged as failed research because
        // a word list "expected" research. Only an answer that actually researched is measured.
        if (hasAttachment || answer.toolResults.none { it.name == "web_search" ||
            it.name == "read_web_page" }) return null
        return backedShare(answer.text, answer.toolResults, expectResearch = true)
    }

    /** Share of factual sentences backed by a quote or derived from quotes; null when nothing is checkable. */
    private fun backedShare(text: String, records: List<ToolExecutionRecord>, expectResearch: Boolean =
        false): Double? {
        val result = (assemble(text, records, AnswerSourceFlow().sessionSources(records), expectResearch)
            as? ChatAnswerAssembler.Outcome.Verified)?.result ?: return null
        if (result.factualCount == 0) return null
        return result.segments.count { it.status == CitedAnswerVerifier.Status.SUPPORTED ||
            it.status == CitedAnswerVerifier.Status.DERIVED }.toDouble() / result.factualCount
    }
    /** A revision that loses its evidence (or all its facts) never replaces a better-backed answer. */
    internal fun preferOriginal(original: String, revised: String, records: List<ToolExecutionRecord>): Boolean {
        val before = backedShare(original, records) ?: return false
        if (before == 0.0) return false   // nothing in it was backed: leaving those facts out is not a loss
        val after = backedShare(revised, records) ?: return true
        return before > after
    }
    /** W2: the revision names the pages actually read, so the model can cite them by their sourceId. */
    internal fun pagesRead(records: List<ToolExecutionRecord>): String {
        val pages = records.filter { it.name == "read_web_page" && it.success }.mapNotNull {
            runCatching { JSONObject(it.output) }.getOrNull()?.takeIf { o -> o.optBoolean("success", true) }
                ?.let { o -> o.optString("sourceId") to o.optString("url") }
        }.filter { it.first.isNotBlank() }.distinct()
        if (pages.isEmpty()) return ""
        val order = org.ecangi.agent.iaaa.cite.FreeAnswer.pages(records)
        return "\nPages read in this reply, with the number to cite each by:\n" +
            pages.joinToString("\n") { "- [${order.indexOf(it.first) + 1}] (sourceId ${it.first}): ${it.second}" }
    }
    /** The app's reviewer: citation revision, plus the independent critic for long research reports (R1). */
    fun reviewerFor(provider: LLMProvider, question: String,
                    left: (List<String>) -> Unit = {}, judged: (CompletionJudge.Finding?) -> Unit = {}): suspend (
                        String, List<ToolExecutionRecord>) -> String? {
        var before: CompletionJudge.Finding? = null
        var worked = -1
        var memoryAsked = false
        var previous: String? = null   // the answer before this one, when only its completeness was sent back
        return { text, records ->
        val said = (AnswerEnvelopeParser.parse(text) as? AnswerEnvelopeParser.Parsed.Ok)?.envelope?.answer ?: text
        // Both readings are independent of each other, so he waits for the longer one only.
        var unread: String? = null
        val work = coroutineScope {
            val asked = kotlin.coroutines.coroutineContext[OwnerRequest]?.said ?: listOf(question)
            val memory = if (memoryAsked || !FromMemory.applies(records)) null else async {
                FromMemory.request(provider, asked, said, records) }
            val finished = async { if (!CompletionJudge.needed(said, records)) null else
                CompletionJudge.judge(provider, coroutineContext[OwnerRequest]?.said ?: listOf(question), said,
                    records) }
            // C5.4: revision sees what quotes do not state
            org.ecangi.agent.iaaa.cite.SemanticJudge.assessSafely(provider, text, records)
            unread = memory?.await()?.also { memoryAsked = true }
            finished.await()
        }
        judged(work)
        // An answer that was corrected is checked again. It goes back once more only when that closes gaps or brought
        // new work: a check that keeps finding as much as before is not argued with for ever.
        val again = before.let { it == null || records.size > worked || (work?.points ?: 0) < it.points }
        // Nothing was gained without new work: he gets the earlier answer, unless it said something that was not so.
        val first = before
        val earlier = previous?.takeIf { work != null && first != null && records.size == worked &&
            first.untrue.isEmpty() && first.contradictions.isEmpty() && work.points >= first.points }
        kotlin.coroutines.coroutineContext[CompletionJudge.Best]?.earlier = earlier
        before = work; worked = records.size
        // Word-list reviews of his request (translation, table/list/length shape) removed by the owner's rule (Dec 12
        // 2026).
        val evidence = unread?.let { it + " " + SAME_FORM } ?: review(text, records)
        val unfinished = CompletionJudge.request(work).takeIf { again }
        previous = text.takeIf { unfinished != null && evidence == null }
        // What goes back may still be corrected; only what stays when nothing goes back is told to him.
        left(if (unfinished != null || evidence != null) emptyList() else
            WhatIsLeft.of(if (earlier != null) first else work))
        (unfinished?.let { it + "\n" + (evidence ?: SAME_FORM) } ?: evidence).also {
            println("FREE EXAM BACK said=" + said.replace("\n", " ").take(260) + " tools=" + records.map { r -> r.name } + " => " + it.orEmpty().replace("\n", " ").take(500)) }
    }
    }

    internal fun review(text: String, records: List<ToolExecutionRecord>): String? {
        val parsed = AnswerEnvelopeParser.parse(text) as? AnswerEnvelopeParser.Parsed.Ok
        val researchUsed = records.any { it.name == "web_search" || it.name == "read_web_page" }
        val sources = AnswerSourceFlow().sessionSources(records)
        if (researchUsed && parsed != null && parsed.envelope.citations.isEmpty()) {
            if (sources.values.none { it.isNotBlank() }) {
                return "No readable source text was obtained. Do not invent citations or treat search snippets as evidence. " +
                    "State what could not be verified and keep supported tool results separate. " + SAME_FORM
            }
            return "You read pages but the answer names none. Put the number of its page after each sentence that comes from one, and say which statements are your own conclusion. Do not invent evidence; state what could not be verified. " + SAME_FORM +
                pagesRead(records)
        }
        val outcome = assemble(text, records, sources)
        return if (outcome is ChatAnswerAssembler.Outcome.Verified)
            ReviewFindings.of(outcome.result, records, sources)?.plus(pagesRead(records)) else null
    }

}
