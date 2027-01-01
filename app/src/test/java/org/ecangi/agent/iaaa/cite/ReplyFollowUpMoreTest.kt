package org.ecangi.agent.iaaa.cite

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyFollowUpMoreTest {
    private val cite = CitedAnswerVerifier.Citation(1, "page-1", "The report records 500 units.")

    private fun encoded(mode: CitedAnswerVerifier.Mode, supportedSegments: Boolean = true): String {
        val status = if (supportedSegments) CitedAnswerVerifier.Status.SUPPORTED else CitedAnswerVerifier.Status.PLAIN
        val markers = if (supportedSegments) listOf(1) else emptyList()
        val segments = listOf(
            CitedAnswerVerifier.Segment("500 units [1].", status, markers, null),
            CitedAnswerVerifier.Segment("So it grew.", CitedAnswerVerifier.Status.DERIVED, emptyList(), null),
            CitedAnswerVerifier.Segment("Maybe more [2].", CitedAnswerVerifier.Status.UNVERIFIED, listOf(2), "x"),
            CitedAnswerVerifier.Segment("Hello.", CitedAnswerVerifier.Status.PLAIN, emptyList(), null)
        )
        val result = CitedAnswerVerifier.Result(mode, segments, mapOf(1 to cite), emptyMap())
        return VerificationCodec.encode(result)
    }

    private fun reply(question: String, verification: String?): String {
        val answer = ReplyFollowUp.provenanceAnswer(question, verification)
        assertNotNull(answer)
        return JSONObject(answer!!.text).getString("answer")
    }

    @Test fun englishReliabilityQuestionReportsTheSavedCounts() {
        val text = reply("How reliable was your previous answer?", encoded(CitedAnswerVerifier.Mode.RESEARCH))
        assertTrue(text, text.contains("1 segments as quote-backed, 1 as derived, 1 as unverified"))
        assertTrue(text.contains("1 as unclassified"))
    }

    @Test fun arabicReliabilityQuestionReportsTheSavedCounts() {
        val text = reply("ما موثوقية الجواب السابق؟", encoded(CitedAnswerVerifier.Mode.RESEARCH))
        assertTrue(text, text.contains("مقطع مدعوم باقتباس"))
        assertFalse(text.contains("ما عندي دليل"))
    }

    @Test fun frenchReliabilityQuestionReportsTheSavedCounts() {
        val research = encoded(CitedAnswerVerifier.Mode.RESEARCH)
        val text = reply("Quelle est la fiabilité de ta dernière réponse ?", research)
        assertTrue(text, text.contains("étayés par des citations"))
    }

    @Test fun withoutResearchEvidenceEveryLanguageSaysThereIsNoSavedEvidence() {
        val chat = encoded(CitedAnswerVerifier.Mode.CHAT)
        assertTrue(reply("how reliable is the last reply", chat).contains("enough saved evidence"))
        assertTrue(reply("شو موثوقية الرد", null).contains("ما عندي دليل"))
        assertTrue(reply("votre réponse précédente est-elle fiable ?", null).contains("fiabilité de la réponse"))
        val unsupported = encoded(CitedAnswerVerifier.Mode.RESEARCH, supportedSegments = false)
        assertTrue(reply("how reliable was your last answer", unsupported).contains("enough saved evidence"))
    }

    @Test fun theProvenanceAnswerIsAnEmptyChatEnvelope() {
        val answer = ReplyFollowUp.provenanceAnswer("how reliable was the previous reply", null)!!
        assertEquals("chat", JSONObject(answer.text).getString("mode"))
        assertEquals(0, JSONObject(answer.text).getJSONArray("citations").length())
        assertTrue(answer.toolResults.isEmpty())
        assertEquals(0, answer.modelRounds)
        assertNull(ReplyFollowUp.provenanceAnswer("what is the weather", null))
    }

    @Test fun lebaneseVariantsOfTheReliabilityQuestionAreRecognised() {
        assertTrue(ReplyFollowUp.isDirect("ما مدى موثوقية الجواب الذي أعطيتني إياه؟"))
        assertTrue(ReplyFollowUp.isDirect("شو موثوقية الجواب اللي عطيتني ياه"))
        assertTrue(ReplyFollowUp.isDirect("Votre réponse précédente est-elle fiable ?"))
        assertFalse(ReplyFollowUp.isDirect("how reliable was your previous answer about taxes"))
    }

    @Test fun appointmentTimeChangesAreDirectButIncompleteOnesAreNot() {
        assertTrue(ReplyFollowUp.isDirect("عدل الموعد عالساعة 5 مساء"))
        assertTrue(ReplyFollowUp.isDirect("غير لي موعدي على الساعة 10:30 pm"))
        assertFalse(ReplyFollowUp.isDirect("عدل الموعد عالساعة"))
        assertFalse(ReplyFollowUp.isDirect("hello there"))
    }

    @Test fun theModelNoteCountsEvidenceAndNeverMutatesTheOriginalPrompt() {
        val research = encoded(CitedAnswerVerifier.Mode.RESEARCH)
        val note = ReplyFollowUp.evidenceNote(research)!!
        assertTrue(note, note.contains("1 segment(s) backed by saved quotes, 1 derived"))
        assertTrue(note.contains("1 unverified, 1 not classified"))
        val system = JSONArray().put(JSONObject().put("role", "system").put("content", "base"))
        val extended = ReplyFollowUp.attachEvidence(system, research)
        assertEquals(2, extended.length())
        assertEquals(note, extended.getJSONObject(1).getString("content"))
        assertEquals(1, system.length())
    }

    @Test fun anUnreadableVerificationGivesNoNote() {
        assertNull(ReplyFollowUp.evidenceNote("not json"))
        assertNull(ReplyFollowUp.evidenceNote(""))
        val chat = ReplyFollowUp.evidenceNote(encoded(CitedAnswerVerifier.Mode.CHAT))
        assertTrue(chat!!.contains("no saved quote evidence"))
    }
}
