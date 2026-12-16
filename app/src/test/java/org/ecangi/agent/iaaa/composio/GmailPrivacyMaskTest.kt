package org.ecangi.agent.iaaa.composio
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
class GmailPrivacyMaskTest {
    @Test fun repeatedMaskingNeverReintroducesSensitiveFixtureDigits() {
        val raw = "Card 4111-1111-1111-1111. OTP: 123-456. Meeting tomorrow."
        val masked = GmailPrivacyMask.mask(raw)
        assertFalse(masked.contains("4111"))
        assertFalse(masked.contains("123-456"))
        assertTrue(masked.contains("[card number hidden]"))
        assertTrue(masked.contains("[code hidden]"))
        assertTrue(masked.contains("Meeting tomorrow."))
        assertEquals(masked, GmailPrivacyMask.mask(masked))
    }
}
