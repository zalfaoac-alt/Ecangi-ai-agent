package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyFollowUpTest {
    @Test fun directDialectRequestDoesNotCaptureQuestionsAboutTheDialect() {
        assertTrue(ReplyFollowUp.isDirect("هل تستطيع الإجابة باللهجة اللبنانية؟"))
        assertTrue(ReplyFollowUp.isDirect("Can you speak in Lebanese Arabic?"))
        assertTrue(ReplyFollowUp.isDirect("Pouvez-vous répondre en arabe libanais ?"))
        assertFalse(ReplyFollowUp.isDirect("Can you research publications in Lebanese Arabic?"))
        assertFalse(ReplyFollowUp.isDirect("هل تستطيع الجواب باللهجة اللبنانية عن أصل اسم طرابلس؟"))
    }

    @Test fun explicitVerificationIsNotReportedAsAReviewOfSavedMetadata() {
        assertNotNull(ReplyFollowUp.provenanceAnswer("ما موثوقية الجواب السابق؟", null))
        assertNull(ReplyFollowUp.provenanceAnswer("ما موثوقية الجواب السابق؟ تحقّق منه من جديد.", null))
        assertNull(ReplyFollowUp.provenanceAnswer("Verify your previous answer against official sources.", null))
        assertNull(ReplyFollowUp.provenanceAnswer("Vérifie ta dernière réponse.", null))
    }

    @Test fun theModelIsToldWhatTheCheckerFoundInsteadOfACannedReply() {
        val id = "11111111-1111-4111-8111-111111111111"
        val quote = "The first independent report records 500 units in its verified sample."
        val check = CitedAnswerVerifier.QuoteCheck { _, q -> if (q == quote) null else "no_matching_quote" }
        val research = VerificationCodec.encode(CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "500 units [1].", listOf(CitedAnswerVerifier.Citation(1, id, quote)), check))
        assertNotNull(ReplyFollowUp.evidenceNote(research))
        val chat = VerificationCodec.encode(CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.CHAT, false, "Hello!",
            emptyList(), check))
        assertTrue(ReplyFollowUp.evidenceNote(chat)!!.contains("no saved quote evidence"))
        assertNull(ReplyFollowUp.evidenceNote(null))
        val system = org.json.JSONArray().put(org.json.JSONObject().put("role", "system").put("content", "x"))
        assertEquals(2, ReplyFollowUp.attachEvidence(system, research).length())
        assertEquals(1, ReplyFollowUp.attachEvidence(system, null).length())
    }
}
