package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodecTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val quote = "The first independent report records 500 units in its verified sample."
    private val check = CitedAnswerVerifier.QuoteCheck { _, q -> if (q == quote) null else "no_matching_quote" }

    @Test fun everyLabelSurvivesARoundTrip() {
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true,
            "**Summary**: 500 units [1].\n\n| Report | Units |\n|---|---|\n| Later | 900 [2] |\n\nOverall 500 units.",
            listOf(Citation(1, id, quote), Citation(2, null, "Made up \"quoted\" text\nwith a newline.")), check)
        val back = VerificationCodec.decode(VerificationCodec.encode(r))
        assertEquals(r, back)
        assertEquals(AnswerAnnotator.annotate(r), AnswerAnnotator.annotate(back!!))
    }

    @Test fun chatAnswerRoundTrips() {
        val r = CitedAnswerVerifier.verify(Mode.CHAT, false, "Hello!", emptyList(), check)
        assertEquals(r, VerificationCodec.decode(VerificationCodec.encode(r)))
    }

    @Test fun anythingUnreadableGivesNullNeverAPartialResult() {
        assertNull(VerificationCodec.decode(null))
        assertNull(VerificationCodec.decode(""))
        assertNull(VerificationCodec.decode("not json"))
        assertNull(VerificationCodec.decode("{\"v\":2}"))
        assertNull(VerificationCodec.decode("{\"v\":1,\"mode\":\"research\"}"))
        assertNull(VerificationCodec.decode(VerificationCodec.encode(
            CitedAnswerVerifier.verify(Mode.CHAT, false, "Hi", emptyList(), check)).replace("\"CHAT\"", "\"OTHER\"")))
    }

    @Test fun mutatedWireTypesCannotRestoreAnApparentlyVerifiedAnswer() {
        val original = VerificationCodec.encode(
            CitedAnswerVerifier.verify(Mode.CHAT, false, "Hello!", emptyList(), check))
        val bad = listOf<org.json.JSONObject.() -> Unit>(
            { put("v", "1") },
            { put("v", 1.5) },
            { put("usedPrivate", "not known") },
            { put("bound", "bad object") },
            { getJSONArray("segments").getJSONObject(0).put("m", org.json.JSONArray().put(1.9)) }
        )
        val accepted = bad.mapIndexedNotNull { i, change ->
            val json = org.json.JSONObject(original).apply(change)
            i.takeIf { VerificationCodec.decode(json.toString()) != null }
        }
        assertEquals(emptyList<Int>(), accepted)
    }

}
