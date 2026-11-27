package org.ecangi.agent.iaaa.phone

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class PhoneIntentsTest {
    @Test fun timesOfDay() {
        assertEquals(7 to 30, PhoneIntents.timeOfDay("7:30"))
        assertEquals(19 to 5, PhoneIntents.timeOfDay("19.05"))
        assertNull(PhoneIntents.timeOfDay("25:00"))
        assertNull(PhoneIntents.timeOfDay("tomorrow"))
    }

    @Test fun localDateTimes() {
        assertEquals(0L, PhoneIntents.epochMillis("1970-01-01T00:00", ZoneId.of("UTC")))
        assertNull(PhoneIntents.epochMillis("3 December"))
    }

    @Test fun lebaneseNumbersBecomeInternational() {
        assertEquals("9613123456", PhoneIntents.internationalDigits("03 123 456"))
        assertEquals("9613123456", PhoneIntents.internationalDigits("+961 3 123 456"))
        assertEquals("9613123456", PhoneIntents.internationalDigits("00961-3-123456"))
        assertNull(PhoneIntents.internationalDigits("12"))
    }

    @Test fun whatsappLinksCarryTheText() {
        assertEquals("https://wa.me/9613123456?text=%D9%85%D8%B1%D8%AD%D8%A8%D8%A7%20Sami", PhoneIntents.whatsappUrl("03 123456", "مرحبا Sami"))
        assertTrue(PhoneIntents.whatsappUrl(null, "hi").startsWith("https://wa.me/?text="))
    }

    @Test fun phoneActionsNeedTheOwnersOwnWords() {
        assertTrue(PhoneIntents.ownerAsked("set_alarm", "نبهني الساعة 7"))
        assertTrue(PhoneIntents.ownerAsked("compose_message", "ابعت رسالة واتساب لسامي"))
        assertTrue(PhoneIntents.ownerAsked("dial", "اتصل بأمي"))
        assertFalse(PhoneIntents.ownerAsked("dial", "ما هي عاصمة فرنسا؟"))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", "ترجم هذا النص"))
    }
}
