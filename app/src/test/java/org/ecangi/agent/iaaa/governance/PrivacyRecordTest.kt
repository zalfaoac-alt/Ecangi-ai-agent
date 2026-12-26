package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.governance.PrivateValues.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class PrivacyRecordTest {
    @Test fun theSameConversationSentAgainIsNotCountedTwice() {
        val before = PrivacyRecord.state.value.requests
        PrivacyRecord.sent(mapOf(Kind.IBAN to 2))
        PrivacyRecord.sent(mapOf(Kind.IBAN to 2))
        PrivacyRecord.sent(emptyMap())
        val now = PrivacyRecord.state.value
        assertEquals(before + 3, now.requests)
        assertEquals(2, now.hidden[Kind.IBAN])
        assertEquals(emptyMap<Kind, Int>(), now.last)
    }
}
