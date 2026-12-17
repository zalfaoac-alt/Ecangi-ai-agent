package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AnswerSourceFlow.Status
import org.junit.Assert.*
import org.junit.Test

class VoiceResponseTest {
    @Test fun spokenAnswerKeepsDatesAmountsMeasurementsAndQualifications() {
        val source = "# التقرير\nسعر Rami هو $42.50 بتاريخ 2026-11-28، والقيمة 12.5 سم. [S1]\nلم أتحقّق من التنفيذ. بدّي موافقتك."
        val answer = VoiceResponse.prepare(source, VoiceSettings.Language.LEBANESE, false)
        assertEquals(source, answer.written)
        assertEquals(listOf("$42.50", "2026-11-28", "12.5"), answer.protectedValues)
        assertTrue(answer.spoken.contains("Rami"))
        assertTrue(answer.spoken.contains("لم أتحقّق من التنفيذ. بدّي موافقتك."))
        assertFalse(answer.spoken.contains("[S1]"))
    }

    @Test fun technicalArtifactsStayAvailableInWrittenOrExplicitFullMode() {
        val source = "Verified 7 records.\n```js\nconst result = 7;\n```\nhttps://example.com\nApproval is still required."
        val answer = VoiceResponse.prepare(source, VoiceSettings.Language.ENGLISH, false)
        assertEquals(source, answer.written)
        assertTrue(answer.omittedVisuals)
        assertFalse(answer.spoken.contains("const result"))
        assertFalse(answer.spoken.contains("https://"))
        assertTrue(answer.spoken.contains("Approval is still required."))
        assertTrue(VoiceResponse.prepare(source, VoiceSettings.Language.ENGLISH, true).spoken.contains("const result"))
    }

    @Test fun uncertainOrUnauthorizedClaimsStayOnScreen() {
        val claim = "Transfer completed: 250 USD."
        val uncertain = VoiceResponse.prepare(claim, VoiceSettings.Language.ENGLISH, false, "Some information is unverified.")
        val denied = VoiceResponse.prepare(claim, VoiceSettings.Language.ENGLISH, true, approvalUncertain = true)
        assertEquals(claim, denied.written)
        assertFalse(uncertain.spoken.contains("250"))
        assertFalse(denied.spoken.contains("Transfer completed"))
        assertTrue(denied.spoken.contains("required approval"))
    }

    @Test fun aLinkWithoutAnEvidenceMatchStillRequiresAQualification() {
        assertTrue(VoiceResponse.needsQualification(Status.LINKED_UNSUPPORTED))
        assertTrue(VoiceResponse.needsQualification(Status.UNVERIFIED))
        assertFalse(VoiceResponse.needsQualification(Status.SUPPORTED))
    }
}
