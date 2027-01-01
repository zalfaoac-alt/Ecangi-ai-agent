package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.governance.PrivateValues.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateValuesTest {
    private fun kinds(text: String) = PrivateValues.find(text).map { it.kind }
    private fun only(text: String) = PrivateValues.find(text).single().let { text.substring(it.range) to it.kind }

    @Test fun everyKindIsFoundInAnyLanguage() {
        listOf(
            Triple("بطاقتي 4111 1111 1111 1111 تنتهي قريباً", "4111 1111 1111 1111", Kind.CARD),
            Triple("بطاقتي ٤١١١ ١١١١ ١١١١ ١١١١", "٤١١١ ١١١١ ١١١١ ١١١١", Kind.CARD),
            Triple("Amex 3782 822463 10005.", "3782 822463 10005", Kind.CARD),
            Triple("4111-1111-1111-1111", "4111-1111-1111-1111", Kind.CARD),
            Triple("IBAN LB62099900000001001901229114 merci", "LB62099900000001001901229114", Kind.IBAN),
            Triple("mon compte FR14 2004 1010 0505 0001 3M02 606 est ouvert", "FR14 2004 1010 0505 0001 3M02 606",
            Kind.IBAN),
            Triple("رقم حسابي في البنك هو 0012345678", "0012345678", Kind.ACCOUNT),
            Triple("account number: 12-345-678", "12-345-678", Kind.ACCOUNT),
            Triple("1234567890123456 口座", "1234567890123456", Kind.ACCOUNT),
            Triple("كلمة السر: Zx9!pq", "Zx9!pq", Kind.SECRET),
            Triple("my password is hunter22 ok", "hunter22", Kind.SECRET),
            Triple("رمز التحقق 482913", "482913", Kind.SECRET),
            Triple("пароль: zima", "zima", Kind.SECRET),
            Triple("sk-abcdefghijklmnopqrstuv", "sk-abcdefghijklmnopqrstuv", Kind.KEY),
            Triple("اتصل بـ +961 3 123 456 غداً", "+961 3 123 456", Kind.PHONE),
            Triple("write to sami.k@example.com.", "sami.k@example.com", Kind.EMAIL)
        ).forEach { (text, value, kind) -> assertEquals(text, value to kind, only(text)) }
    }

    @Test fun hisRecoveryCodeIsFoundWithoutALabel() {
        val code = RecoveryCode.create()
        assertTrue(kinds("هذا هو $code").contains(Kind.KEY))
    }

    @Test fun ordinaryNumbersAndWordsStay() {
        listOf("عندي 3 مواعيد و250.75 دولار", "الساعة 11:05 يوم 2026-12-26", "at 1766750000000 ms",
            "0.12345678901234567", "احسب 1234567890123 × 2", "2 + 1234567890123456", "chat_1234567890123456",
            "https://x.com/user/status/4111111111111111 اقرأ", "كيف أغيّر كلمة السر؟", "password reset page",
            "the pin fell", "version 10.2.33.4", "03 123456", "1 234 567 890 123", "AB12 CD34", "a @ b.com"
        ).forEach { assertEquals(it, emptyList<Kind>(), kinds(it)) }
    }

    @Test fun aSpacedWordAfterTheIbanIsNotPartOfIt() =
        assertEquals("GB82 WEST 1234 5698 7654 32" to Kind.IBAN, only("GB82 WEST 1234 5698 7654 32 for rent"))

    @Test fun onlyMoneyIdentifiersAreFinancial() {
        assertTrue(PrivateValues.financial("4111111111111111"))
        assertEquals(false, PrivateValues.financial("sami@example.com"))
    }

    @Test fun aLongConversationIsReadInTime() {
        val text = "سطر عادي فيه 12 رقماً و3.5 كلمات abc-def ghi@ 2026-12-26 ".repeat(5_000)
        val started = System.nanoTime()
        PrivateValues.find(text)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
    }
}
