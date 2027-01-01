package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.ChatAnswerAssembler
import org.ecangi.agent.iaaa.cite.AnswerVerification.assemble
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.json.JSONObject

/** Evidence review and revision policy; the turn retains ownership of dispatch and memory permits. */
internal object ChatResearchReview {
    /** Detect missing evidence even if a direct factual request did not reach the search tools. */
    internal fun observedResearchShare(answer: AgentAnswer, question: String, hasAttachment: Boolean = false): Double? {
        // Owner's health report, Dec 11 2026: instructions and agenda questions were logged as failed research because a
        // word list "expected" research. Only an answer that actually researched is measured.
        if (hasAttachment || answer.toolResults.none { it.name == "web_search" || it.name == "read_web_page" }) return null
        return backedShare(answer.text, answer.toolResults, expectResearch = true)
    }

    /** Share of factual sentences backed by a quote or derived from quotes; null when nothing is checkable. */
    private fun backedShare(text: String, records: List<ToolExecutionRecord>, expectResearch: Boolean = false): Double? {
        val result = (assemble(text, records, AnswerSourceFlow().sessionSources(records), expectResearch)
            as? ChatAnswerAssembler.Outcome.Verified)?.result ?: return null
        if (result.factualCount == 0) return null
        return result.segments.count { it.status == CitedAnswerVerifier.Status.SUPPORTED ||
            it.status == CitedAnswerVerifier.Status.DERIVED }.toDouble() / result.factualCount
    }
    /** A revision that loses its evidence (or all its facts) never replaces a better-backed answer. */
    internal fun preferOriginal(original: String, revised: String, records: List<ToolExecutionRecord>): Boolean {
        val before = backedShare(original, records) ?: return false
        val after = backedShare(revised, records) ?: return true
        return before > after
    }
    /** W2: the revision names the pages actually read, so the model can cite them by their sourceId. */
    internal fun pagesRead(records: List<ToolExecutionRecord>): String {
        val pages = records.filter { it.name == "read_web_page" && it.success }.mapNotNull {
            runCatching { JSONObject(it.output) }.getOrNull()?.takeIf { o -> o.optBoolean("success", true) }
                ?.let { o -> o.optString("sourceId") to o.optString("url") }
        }.filter { it.first.isNotBlank() }.distinct().take(8)
        if (pages.isEmpty()) return ""
        return "\nPages read in this request (cite them with these sourceIds):\n" +
            pages.joinToString("\n") { "- sourceId ${it.first}: ${it.second}" }
    }
    /** The app's reviewer: citation revision, plus the independent critic for long research reports (R1). */
    fun reviewerFor(provider: LLMProvider, question: String): suspend (String, List<ToolExecutionRecord>) -> String? = { text, records ->
        org.ecangi.agent.iaaa.cite.SemanticJudge.assessSafely(provider, text, records)   // C5.4: revision sees what quotes do not state
        // Word-list reviews of his request (translation, table/list/length shape) removed by the owner's rule (Dec 12 2026).
        review(text, records)
    }

    internal fun review(text: String, records: List<ToolExecutionRecord>): String? {
        val parsed = AnswerEnvelopeParser.parse(text) as? AnswerEnvelopeParser.Parsed.Ok
        val researchUsed = records.any { it.name == "web_search" || it.name == "read_web_page" }
        val sources = AnswerSourceFlow().sessionSources(records)
        if (researchUsed && parsed != null && parsed.envelope.citations.isEmpty()) {
            if (sources.values.none { it.isNotBlank() }) {
                return "No readable source text was obtained. Do not invent citations or treat search snippets as evidence. " +
                    "State what could not be verified and keep supported tool results separate. Answer with the same JSON envelope."
            }
            return "Research tools were used. Revise the answer in research mode with inline citations and verbatim quotes from pages read. Do not invent evidence; state what could not be verified. Answer with the same JSON envelope." +
                pagesRead(records)
        }
        val outcome = assemble(text, records, sources)
        return if (outcome is ChatAnswerAssembler.Outcome.Verified)
            ReviewFindings.of(outcome.result, records, sources)?.plus(pagesRead(records)) else null
    }

}
