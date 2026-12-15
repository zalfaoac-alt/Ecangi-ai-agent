package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailPrivacyAndDuplicateTest {
    @Test fun cardNumbersAndVerificationCodesAreHiddenButOrdinaryNumbersStay() {
        val masked = GmailPrivacyMask.mask("Card 4111 1111 1111 1111 expires soon. Your verification code is 482913.")
        assertFalse(masked.contains("4111"))
        assertFalse(masked.contains("482913"))
        assertTrue(masked.contains("[card number hidden]"))
        assertTrue(masked.contains("[code hidden]"))
        val plain = "Meeting on 12 December at 17:30, room 204, phone 03123456."
        assertEquals(plain, GmailPrivacyMask.mask(plain))
        assertTrue(GmailPrivacyMask.mask("رمز التحقق 123456").contains("[code hidden]"))
        assertTrue(GmailPrivacyMask.mask("Votre code : 7788").contains("[code hidden]"))
    }

    @Test fun anIdenticalWriteWithinFifteenMinutesIsFlaggedOnce() {
        GmailDuplicateGuard.clear()
        val now = 1_000_000_000L
        assertEquals("", GmailDuplicateGuard.warning("k", now, false))
        GmailDuplicateGuard.record("k", now)
        assertTrue(GmailDuplicateGuard.warning("k", now + 5 * 60_000L, false).contains("5 minute"))
        assertTrue(GmailDuplicateGuard.warning("k", now + 60_000L, true).contains("قبل 1 دقيقة"))
        assertEquals("", GmailDuplicateGuard.warning("k", now + 16 * 60_000L, false))
        assertEquals("", GmailDuplicateGuard.warning("other", now + 60_000L, false))
        GmailDuplicateGuard.clear()
    }
}
