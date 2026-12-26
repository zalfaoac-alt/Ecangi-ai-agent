package org.ecangi.agent.cleanv2

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneFullTest {
    @Test fun `a full phone is named as the reason and any other failure is not blamed on it`() {
        for (language in listOf("ar", "en", "fr")) speaking(language) {
            assertNotEquals(PhoneFull.notSaved(true), PhoneFull.notSaved(false))
            assertTrue(PhoneFull.bar().isNotBlank())
        }
        assertTrue(speaking("en") { PhoneFull.notSaved(true) }.contains("full"))
        assertTrue(speaking("ar") { PhoneFull.notSaved(true) }.contains("ممتلئة"))
    }
}
