package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppBusinessDialogTest {
    @Test fun providerAcceptanceIsNotShownAsDelivery() {
        assertTrue(whatsAppSendStatus("accepted").contains("لم يُتحقّق"))
        assertTrue(whatsAppSendStatus("outcome_unknown").contains("غير مؤكدة"))
        assertFalse(whatsAppSendStatus("outcome_unknown").contains("قبل واتساب"))
    }

    @Test fun staleConversationRequiresNewReviewInsteadOfReportingAnUnknownSend() {
        val text = whatsAppSendStatus("stale_conversation")
        assertTrue(text.contains("لم يُرسل"))
        assertTrue(text.contains("أعد قراءة"))
    }

    @Test fun signedDeliveryAndFailureHaveDistinctLabels() {
        assertTrue(whatsAppSendStatus("delivered").contains("أكّد واتساب تسليم"))
        assertTrue(whatsAppSendStatus("read").contains("قراءة"))
        assertTrue(whatsAppSendStatus("failed").contains("فشل"))
        assertTrue(whatsAppSendStatus("sent").contains("لم يتأكد"))
    }
}
