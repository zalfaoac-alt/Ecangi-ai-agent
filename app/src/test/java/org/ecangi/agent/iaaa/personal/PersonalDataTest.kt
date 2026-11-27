package org.ecangi.agent.iaaa.personal

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PersonalDataTest {
    private val utc = ZoneId.of("UTC")

    @Test fun rangesAreWholeDaysAndCapped() {
        val (s, e) = PersonalData.range(LocalDate.of(1970, 1, 1), 2, utc)
        assertEquals(0L, s); assertEquals(2 * 86_400_000L, e)
        assertEquals(31 * 86_400_000L, PersonalData.range(LocalDate.of(1970, 1, 1), 400, utc).second)
    }

    @Test fun eventsAreListedWithLocalTimes() {
        val json = PersonalData.events(listOf(Triple("Dentist", 3_600_000L, 7_200_000L)), listOf("Jounieh"), utc)
        assertEquals("1970-01-01T01:00", json.getJSONObject(0).getString("start"))
        assertEquals("Jounieh", json.getJSONObject(0).getString("location"))
    }

    @Test fun oneTimeCodesAreRecognised() {
        assertTrue(PersonalData.isSecretNotification("Your verification code is 482913"))
        assertTrue(PersonalData.isSecretNotification("رمز التحقق الخاص بك 5521"))
        assertTrue(PersonalData.isSecretNotification("483920 is your WhatsApp code"))
        assertTrue(PersonalData.isSecretNotification("Your WhatsApp code: 123-456"))
        assertTrue(PersonalData.isSecretNotification("one-time password is 482913"))
        assertTrue(PersonalData.isSecretNotification("رمز التحقق ٤٨٢٩١٣"))
        assertTrue(PersonalData.isSecretNotification("USD 50 debited from your card"))
        assertFalse(PersonalData.isSecretNotification("Sami: see you at 7 tonight"))
        assertFalse(PersonalData.isSecretNotification("Your order 2026 has shipped"))
    }
}
