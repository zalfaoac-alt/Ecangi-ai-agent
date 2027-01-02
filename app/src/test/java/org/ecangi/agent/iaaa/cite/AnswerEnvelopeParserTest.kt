package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerEnvelopeParserTest {
    private fun ok(raw: String) = (AnswerEnvelopeParser.parse(raw) as Parsed.Ok).envelope
    private fun reason(raw: String) = (AnswerEnvelopeParser.parse(raw) as Parsed.Invalid).reason

    @Test fun chatEnvelopeParses() {
        val e = ok("""{"mode":"chat","answer":"Hello!","citations":[]}""")
        assertEquals(CitedAnswerVerifier.Mode.CHAT, e.mode)
        assertEquals("Hello!", e.answer)
        assertTrue(e.citations.isEmpty())
    }

    @Test fun researchEnvelopeInJsonFenceParses() {
        val e = ok("```json\n{\"mode\":\"research\",\"answer\":\"A " +
            "[1].\",\"citations\":[{\"n\":1,\"sourceId\":\"x\",\"quote\":\"q\"}]}\n```")
        assertEquals(CitedAnswerVerifier.Citation(1, "x", "q"), e.citations.single())
    }

    @Test fun renamedSourceIdKeysAreRead() {
        val e = ok("""{"mode":"research","answer":"A [1][2][3].","citations":[{"n":1,"source_id":"a","quote":"q"},""" +
            """{"n":2,"sourceID":"b","quote":"q"},{"n":3,"quote":"q"}]}""")
        assertEquals(listOf("a", "b", null), e.citations.map { it.sourceId })
    }

    @Test fun missingOrNullCitationsMeanNone() {
        assertTrue(ok("""{"mode":"chat","answer":"Hi"}""").citations.isEmpty())
        assertTrue(ok("""{"mode":"chat","answer":"Hi","citations":null}""").citations.isEmpty())
    }

    @Test fun nullQuoteStaysNull() {
        assertNull(ok("""{"mode":"research","answer":"A [1].","citations":[{"n":1,"sourceId":"x","quote":null}]}""").citations.single().quote)
    }

    @Test fun invalidShapesAreRejectedWithReasons() {
        assertEquals("no_json_object", reason("Hello there"))
        assertEquals("json_parse_failed", reason("{broken"  + "}"))
        assertEquals("bad_mode", reason("""{"mode":"other","answer":"x"}"""))
        assertEquals("empty_answer", reason("""{"mode":"chat","answer":"  "}"""))
        assertEquals("empty_answer", reason("""{"mode":"chat","answer":null}"""))
        assertEquals("bad_citations", reason("""{"mode":"chat","answer":"x","citations":"none"}"""))
        assertEquals("bad_citation", reason("""{"mode":"chat","answer":"x","citations":[5]}"""))
    }

    @Test fun legacyArrayDetection() {
        assertTrue(AnswerEnvelopeParser.isLegacyClaimsArray("[{\"text\":\"a\"}]"))
        assertTrue(AnswerEnvelopeParser.isLegacyClaimsArray("```json\n[{\"text\":\"a\"}]\n```"))
        assertFalse(AnswerEnvelopeParser.isLegacyClaimsArray("""{"mode":"research","answer":"A [1]."}"""))
    }

    @Test fun envelopeShapeIsIndependentOfNumbers() {
        assertFalse(AnswerEnvelopeParser.looksLikeEnvelope("I can help in 3 ways"))
        assertFalse(AnswerEnvelopeParser.looksLikeEnvelope("Use {\"a\":1} as an example"))
        assertFalse(AnswerEnvelopeParser.looksLikeEnvelope("```kotlin\nval x = 1\n```"))
        assertTrue(AnswerEnvelopeParser.looksLikeEnvelope("```json\n{\"answer\":\"Hi"))
        assertTrue(AnswerEnvelopeParser.looksLikeEnvelope("prefix \"answer\":\"Hi"))
        assertFalse(AnswerEnvelopeParser.looksLikeEnvelope("x".repeat(400) + "\"answer\""))
    }
    @Test fun confidencePreservesTypedProbabilitiesAndDoesNotOfferAnApproval() {
        val raw = """{"mode":"chat","answer":"Done.","citations":[],"claimed_actions":[],
            "confidence":{"action_outcome":0.97,"calculation":1,"memory_recall":0,"owner_private_note":0.9}}"""
        val e = ok(raw)
        assertEquals(mapOf(ClaimType.ACTION_OUTCOME to 0.97, ClaimType.CALCULATION to 1.0,
            ClaimType.MEMORY_RECALL to 0.0), e.confidence)
        assertEquals("Done.", e.answer)
        assertEquals(emptyList<String>(), AnswerEnvelopeParser.actionClaims(raw))
    }

    @Test fun confidenceIsOptionalAndRejectsCoercionAndOutOfRangePerClaim() {
        val raw = """{"mode":"research","answer":"A [1].","citations":[{"n":1,"sourceId":"a","quote":"q"}],
            "confidence":{"current_fact":"0.7","general_fact":1.1,"app_data":false,"calculation":0.4}}"""
        val e = ok(raw)
        assertEquals(mapOf(ClaimType.CALCULATION to 0.4), e.confidence)
        assertEquals(CitedAnswerVerifier.Citation(1, "a", "q"), e.citations.single())
        assertTrue(ok("""{"mode":"chat","answer":"Hello"}""").confidence.isEmpty())
        assertTrue(ok("""{"mode":"chat","answer":"Hello","confidence":[1]}""").confidence.isEmpty())
    }

    /** COM-R01: nothing is turned into something else, and nothing is passed over in silence. */
    @Test fun everyFieldMustBeOfItsOwnType() {
        fun cited(row: String) = reason("""{"mode":"research","answer":"A [1].","citations":[$row]}""")
        for (answer in listOf("""{"a":1}""", "[1]", "5", "true"))
            assertEquals(answer, "bad_answer", reason("""{"mode":"chat","answer":$answer}"""))
        for (n in listOf("1.9", "1.0", "\"1\"", "0", "1000", "-1", "4294967297", "null", "true"))
            assertEquals(n, "bad_citation_number", cited("""{"n":$n,"sourceId":"x","quote":"q"}"""))
        assertEquals("bad_citation_number", cited("""{"sourceId":"x","quote":"q"}"""))
        assertEquals("bad_citation", cited("""{"n":1,"sourceId":{"id":"x"},"quote":"q"}"""))
        assertEquals("bad_citation", cited("""{"n":1,"sourceId":"x","quote":["q"]}"""))
        assertEquals("bad_mode", reason("""{"mode":["chat"],"answer":"x"}"""))
    }

    @Test fun nothingMayFollowTheOneObject() {
        val one = """{"mode":"chat","answer":"Hi","citations":[],"claimed_actions":[]}"""
        for (after in listOf(one, "Hope this helps", "}", ",")) {
            assertEquals(after, "json_parse_failed", reason("$one $after"))
            assertNull(after, AnswerEnvelopeParser.actionClaims("$one $after"))
        }
        assertEquals("json_parse_failed", reason("```json\n$one\n``` and more"))
        assertEquals("Hi", ok("```json\n$one\n```\n").answer)
        assertEquals("Hi", ok("  $one \n").answer)
    }
}
