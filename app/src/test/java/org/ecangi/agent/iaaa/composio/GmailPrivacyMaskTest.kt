package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertTrue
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

    /** Dot, 63accf68: the same secret in Arabic, Persian or Indian digits; hours, dates and amounts stay. */
    @Test fun digitsOfEveryScriptAreHiddenAlike() {
        for (zero in listOf('٠', '۰', '०')) {
            fun digits(text: String) = text.map { if (it in '0'..'9') zero + (it - '0') else it }.joinToString("")
            val code = digits("123456"); val card = digits("4111 1111 1111 1111")
            assertFalse(GmailPrivacyMask.mask("رمز التحقق: $code").contains(code))
            assertFalse(GmailPrivacyMask.mask("$code is your verification code").contains(code))
            assertEquals("بطاقة [card number hidden] .", GmailPrivacyMask.mask("بطاقة $card ."))
            val plain = digits("الموعد 18:30 يوم 12/2026 والمبلغ 2500")
            assertEquals(plain, GmailPrivacyMask.mask(plain))
        }
    }
}
