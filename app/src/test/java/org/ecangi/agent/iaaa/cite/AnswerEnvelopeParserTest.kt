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
        val e = ok("```json\n{\"mode\":\"research\",\"answer\":\"A [1].\",\"citations\":[{\"n\":1,\"sourceId\":\"x\",\"quote\":\"q\"}]}\n```")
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

    @Test fun trailingDataFractionalMarkersAndConflictingAliasesAreRejected() {
        val head = """{"mode":"research","answer":"A [1].","citations":"""
        assertEquals("json_parse_failed", reason(head + "[]} unrelated trailing data"))
        assertEquals("bad_citation_number", reason(head + """[{"n":1.9,"sourceId":"a","quote":"q"}]}"""))
        assertEquals("ambiguous_source_id", reason(head + """[{"n":1,"sourceId":"a","source_id":"b","quote":"q"}]}"""))
        assertEquals("a", ok(head + """[{"n":1,"sourceId":"a","source_id":"a","quote":"q"}]}""").citations.single().sourceId)
    }
}
