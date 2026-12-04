package org.ecangi.agent.iaaa.cite

import org.junit.Assert.*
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
}
