package org.ecangi.agent.iaaa.execution

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Research checks ported unchanged from the old background worker: every claim needs a quote from a page read. */
class ResearchStepTest {
    private val id = "123e4567-e89b-12d3-a456-426614174000"
    private fun claim(text: String, quote: String? = text, sourceId: String? = id) =
        JSONObject().put("text", text)
            .put("quote", quote ?: JSONObject.NULL).put("sourceId", sourceId ?: JSONObject.NULL)

    @Test fun syntheticSelfVerificationClaimIsNotAcceptedAsFact() {
        val self = "تحققتُ فعلياً من الصفحة والمعلومات المذكورة."
        assertTrue(ResearchStep.selfVerificationClaim(self))
        assertTrue(ResearchStep.selfVerificationClaim("راجعت المصدر بنفسي"))
        assertFalse(ResearchStep.selfVerificationClaim("المحصول ارتفع سنة 2025"))
        val raw = JSONArray().put(claim(self, null, null)).toString()
        try { ResearchStep.verifiedFinal(raw, mapOf(id to "example")); fail("Must not store") }
        catch (e: ResearchStep.VerificationFailure) {
            assertEquals("unverified_claim", e.code)
        }
    }

    @Test fun validSourceQuotationIsAcceptedByExistingPhaseThreeChecker() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val result = ResearchStep.verifiedFinal(
            JSONArray().put(claim(quote)).toString(), mapOf(id to quote))
        assertEquals(quote, result.citations.single().text)
        assertEquals(quote, result.citations.single().quote)
        assertEquals(id, result.citations.single().sourceId)
    }


    @Test fun typedFactWithFourExactKeysIsSupportedWithoutDiscard() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val typed = claim(quote).put("type", "fact")
        val result = ResearchStep.verifiedFinal(
            JSONArray().put(typed).toString(), mapOf(id to quote))
        assertEquals(1, result.citations.size)
        assertEquals(0, result.discarded)
        assertEquals(quote, result.citations.single().quote)
        assertEquals(id, result.citations.single().sourceId)
    }

    @Test fun legacyAndTypedFactsBothProduceCitationsWithoutDiscard() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val raw = JSONArray().put(claim(quote)).put(claim(quote).put("type", "fact"))
        val result = ResearchStep.verifiedFinal(raw.toString(), mapOf(id to quote))
        assertEquals(2, result.citations.size)
        assertEquals(0, result.discarded)
        assertTrue(result.citations.all { it.quote == quote && it.sourceId == id })
    }

    @Test fun typedFactAndAnalysisKeepOnlyFactAndCountDiscard() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val analysis = claim(quote).put("type", "analysis")
        val raw = JSONArray().put(claim(quote).put("type", "fact")).put(analysis)
        val result = ResearchStep.verifiedFinal(raw.toString(), mapOf(id to quote))
        assertEquals(1, result.citations.size)
        assertEquals(1, result.discarded)
        assertEquals(quote, result.citations.single().quote)
    }

    @Test fun calcClaimAloneThrowsVerificationFailure() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val raw = JSONArray().put(claim(quote).put("type", "calc")).toString()
        try {
            ResearchStep.verifiedFinal(raw, mapOf(id to quote))
            fail("Calc-only result must be rejected")
        } catch (e: ResearchStep.VerificationFailure) {
            assertEquals("verification_failed", e.code)
        }
    }

    @Test fun typedFactWithFifthExtraKeyThrowsVerificationFailure() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val extra = claim(quote).put("type", "fact").put("unexpected", true)
        val raw = JSONArray().put(extra).toString()
        try {
            ResearchStep.verifiedFinal(raw, mapOf(id to quote))
            fail("A typed claim with an extra key must not produce citations")
        } catch (e: ResearchStep.VerificationFailure) {
            assertEquals("verification_failed", e.code)
        }
    }

    @Test fun mixedSupportedAndUnverifiedIsPartiallySaved() {
        val quote = "A synthetic irrigation study measured soil moisture over time."
        val raw = JSONArray().put(claim(quote)).put(claim("Source description is not backed", null, null)).toString()
        val result = ResearchStep.verifiedFinal(raw, mapOf(id to quote))
        assertEquals(1, result.citations.size)
        assertEquals(1, result.discarded)
        assertEquals(quote, result.citations.single().text)
        assertFalse(result.citations.any { it.text.contains("Source description") })
    }

    @Test fun unsupportedCitationFromPreviousStepIsRejectedAsUnknownSource() {
        val quote = "The previous investigation reported an experimental outcome."
        val oldSource = "123e4567-e89b-12d3-a456-426614174001"
        val raw = JSONArray().put(claim(quote, quote, oldSource)).toString()
        try { ResearchStep.verifiedFinal(raw, mapOf(id to quote)); fail("Old source must fail") }
        catch (e: ResearchStep.VerificationFailure) {
            assertEquals("unknown_source", e.code)
        }
    }

    @Test fun verificationFailureRetainsPreciseReason() {
        try { ResearchStep.verifiedFinal("not json", emptyMap()); fail("Must reject") }
        catch (e: ResearchStep.VerificationFailure) {
            assertEquals("verification_failed", e.code)
        }
        val raw = JSONArray().put(claim("Some unsupported conclusion.", null, null)).toString()
        try { ResearchStep.verifiedFinal(raw, emptyMap()); fail("Must reject") }
        catch (e: ResearchStep.VerificationFailure) {
            assertEquals("unverified_claim", e.code)
        }
    }

    @Test fun shortQuotationStoresActualFailureCode() {
        val raw = JSONArray().put(claim("Short quote.")).toString()
        try { ResearchStep.verifiedFinal(raw, mapOf(id to "Short quote.")); fail("Must reject") }
        catch (e: ResearchStep.VerificationFailure) {
            assertEquals("quote_too_short", e.code)
        }
    }


    @Test fun nextStepReceivesOnlyVerifiedCheckpointAnswersAsContext() {
        val citations = JSONObject().put("citations", JSONArray().put(JSONObject()
            .put("text", "Verified synthetic final answer.").put("quote", "Verified synthetic final answer.").put("sourceId", id)))
            .put("discarded", 0).toString()
        val previous = ExecutionStore.Step("s1", "Read first", ResearchStep.TOOL, "{}", "check",
            state = ExecutionStore.StepState.DONE, citations = citations)
        val next = ResearchStep.prompt(listOf(previous), "Synthesize next")
        assertTrue(next.contains("Verified synthetic final answer."))
        assertTrue(next.contains("Synthesize next"))
        assertTrue(next.contains("reread original pages"))
    }

    @Test fun citationsSurviveTheStoreRoundTripUnchanged() {
        val stored = JSONObject().put("citations", JSONArray().put(JSONObject()
            .put("text", "A quoted sentence.").put("quote", "A quoted sentence.").put("sourceId", id)))
            .put("discarded", 2).toString()
        val parsed = ResearchStep.parse(stored)
        assertEquals(listOf(ResearchStep.Citation("A quoted sentence.", "A quoted sentence.", id)), parsed)
        assertEquals(2, ResearchStep.discarded(stored))
    }
}
