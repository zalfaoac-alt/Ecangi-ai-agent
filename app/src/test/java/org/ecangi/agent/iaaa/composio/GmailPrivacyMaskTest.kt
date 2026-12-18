package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GmailPrivacyMaskTest {
    @Test fun cardsAndCodesAreHiddenAndPlainTextIsKept() {
        val masked = GmailPrivacyMask.mask("Card 5500 0000 0000 0004. Your OTP is 998877.")
        assertFalse(masked.contains("5500"))
        assertFalse(masked.contains("998877"))
        assertEquals("See you at 18:30 in room 12.", GmailPrivacyMask.mask("See you at 18:30 in room 12."))
    }
}
