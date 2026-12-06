package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AnswerVerificationTest {
    @Test fun missingResearchCannotHideNumericClaimsInAChatEnvelope() {
        val raw = """{"mode":"chat","answer":"The city has 900 residents.","citations":[]}"""
        val unchecked = AnswerVerification.assemble(raw, emptyList(), emptyMap()) as ChatAnswerAssembler.Outcome.Verified
        val expected = AnswerVerification.assemble(raw, emptyList(), emptyMap(), expectResearch = true)
            as ChatAnswerAssembler.Outcome.Verified
        assertEquals(CitedAnswerVerifier.Status.PLAIN, unchecked.result.segments.single().status)
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, expected.result.segments.single().status)
        assertEquals("uncited_number", expected.result.segments.single().reason)
    }

    private val binding = "11111111-1111-4111-8111-111111111111"
    private val excerpt = "The municipal report recorded 25 tonnes of sand."

    private fun read(page: String, truncated: Boolean = false, extractor: String = "jsoup", httpCode: Int = 200): ToolExecutionRecord =
        ToolExecutionRecord("read", "read_web_page", true,
            JSONObject().put("success", true).put("sourceId", binding).put("text", page)
                .put("truncated", truncated).put("httpCode", httpCode).put("extractor", extractor).toString())

    private fun research(assertion: String, page: String = excerpt,
                         records: List<ToolExecutionRecord> = listOf(read(page)),
                         citationId: String = binding, submittedQuote: String = excerpt): CitedAnswerVerifier.Result {
        val raw = JSONObject().put("mode", "research").put("answer", assertion)
            .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", citationId).put("quote", submittedQuote)))
        return (AnswerVerification.assemble(raw.toString(), records, mapOf(binding to page))
            as ChatAnswerAssembler.Outcome.Verified).result
    }

    @Test fun genuineCurrentCitationCanMatchButTheSameQuantityCannotSupportADifferentClaim() {
        val supported = research(excerpt.dropLast(1) + " [1].")
        assertEquals(CitedAnswerVerifier.Status.SUPPORTED, supported.segments.single().status)
        assertEquals(binding, supported.validCitations.getValue(1).sourceId)
        val wrong = research("The municipal report recorded 25 tonnes of gravel [1].")
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, wrong.segments.single().status)
        assertEquals(binding, wrong.validCitations.getValue(1).sourceId)
        val clipped = research(excerpt + " [1]", page = "The following allegation is not established:\n$excerpt")
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, clipped.segments.single().status)
        assertTrue(clipped.validCitations.isNotEmpty())
    }

    @Test fun truncatedReboundConflictingAndNoncurrentReadsNeverConferPositiveStatus() {
        val claim = excerpt + " [1]"
        val variants = listOf(
            research(claim, records = emptyList()),
            research(claim, records = listOf(read(excerpt, truncated = true))),
            research(claim, records = listOf(read(excerpt, httpCode = 206))),
            research(claim, records = listOf(read(excerpt).let { it.copy(output = it.output + " trailing") })),
            research(claim, records = listOf(read(excerpt, extractor = "exa"))),
            research(claim, records = listOf(read(excerpt), read("A conflicting page under the same ID."))),
            research(claim, citationId = "22222222-2222-4222-8222-222222222222")
        )
        for (r in variants) assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, r.segments.single().status)
    }

    @Test fun qualitativeResearchIsNotPlainAndAnOlderOrChangedHistoryBadgeCannotBeRestored() {
        val raw = """{"mode":"chat","answer":"The council approved the motion.","citations":[]}"""
        val checked = AnswerVerification.assemble(raw, emptyList(), emptyMap(), expectResearch = true)
            as ChatAnswerAssembler.Outcome.Verified
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, checked.result.segments.single().status)
        val good = research(excerpt + " [1]")
        val encoded = VerificationCodec.encode(good)
        assertEquals(good, VerificationCodec.decode(encoded))
        assertNull(VerificationCodec.decode(JSONObject(encoded).put("v", 1).toString()))
        assertNull(VerificationCodec.decode(JSONObject(encoded).put("answer", "A separate visible answer.").toString()))
        assertNull(VerificationCodec.decode(JSONObject(encoded).apply {
            val citations = getJSONArray("valid")
            citations.put(citations.getJSONObject(0))
        }.toString()))
        assertNull(VerificationCodec.decode(JSONObject(encoded).apply {
            getJSONArray("segments").getJSONObject(0).put("t", "A different assertion [1].")
        }.toString()))
    }

    @Test fun failedResearchCannotHideAsGeneralChat() {
        val raw = """{"mode":"chat","answer":"The council approved the motion.","citations":[]}"""
        val failed = listOf(ToolExecutionRecord("read", "read_web_page", false, "TIMEOUT"))
        val result = (AnswerVerification.assemble(raw, failed, emptyMap()) as ChatAnswerAssembler.Outcome.Verified).result
        assertEquals(CitedAnswerVerifier.Mode.RESEARCH, result.mode)
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, result.segments.single().status)
    }

    @Test fun richResearchKeepsTheExactSourceAndMarksTablesAndSummaryWithoutBorrowedProof() {
        val answer = "**Summary**\n\n$excerpt [1]\n\n" +
            "| Report | Units |\n|---|---|\n| First | 25 [1] |\n| Later page | 900 |\n\n" +
            "Overall the first report lists 25 tonnes."
        val result = research(answer)
        assertEquals(6, result.factualCount)
        assertEquals(1, result.supportedCount)
        assertEquals(5, result.unverifiedCount)
        assertEquals(binding, result.validCitations.getValue(1).sourceId)
        val render = AnswerAnnotator.annotate(result)
        assertEquals(5, render.count { it == MarkdownLite.FLAG_UNVERIFIED })
        assertEquals(0, render.count { it == MarkdownLite.FLAG_DERIVED })
        assertEquals(result, VerificationCodec.decode(VerificationCodec.encode(result)))
    }

    @Test fun normalizedMatchShowsTheActualPageTextNotTheModelsReplacement() {
        val changed = excerpt.uppercase(java.util.Locale.ROOT)
        val result = research(changed + " [1]", submittedQuote = changed)
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, result.segments.single().status)
        assertEquals(excerpt, result.validCitations.getValue(1).quote)
    }
}
