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
}
