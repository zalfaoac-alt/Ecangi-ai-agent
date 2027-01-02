package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenAnswerTest {
    @Test fun aSentenceOfNothingButAgreementIsAYes() = listOf(
        "نعم", "إيه", "أيوه موافق", "نَعَم!", "أكيد، نفّذ", "تمام يا إيجل", "Yes", "yes, ok",
        "Oui", "d'accord", "I agree", "OK Eagle").forEach { assertEquals(it, true, SpokenAnswer.of(it)) }

    @Test fun oneRefusingWordMakesItANo() = listOf("لا", "لأ", "نعم لا", "لا توافق", "لا شكراً", "إلغِ", "no",
        "yes no stop", "Don't", "non merci",
        "pas d'accord").forEach { assertEquals(it, false, SpokenAnswer.of(it)) }

    @Test fun anythingElseDecidesNothing() = listOf("", "نعم بس بكرا", "نعم غيّر الاسم", "yes but tomorrow",
        "ok later", "ربما", "شو هيدا",
        "oui mais demain", "yesterday", "يا إيجل").forEach { assertNull(it, SpokenAnswer.of(it)) }
}
