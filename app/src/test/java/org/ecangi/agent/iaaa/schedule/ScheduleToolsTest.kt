package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleToolsTest {
    @Test fun schedulingNeedsTheOwnersWords() {
        assertTrue(PhoneIntents.ownerAsked("schedule_daily", PhoneIntents.Owner("كل يوم الساعة 7 أعطني الطقس")))
        assertTrue(PhoneIntents.ownerAsked("remind_at", PhoneIntents.Owner("ذكرني بكرا الساعة 9 بالدوا")))
        assertTrue(PhoneIntents.ownerAsked("cancel_schedule", PhoneIntents.Owner("الغي التذكير اليومي")))
        assertFalse(PhoneIntents.ownerAsked("schedule_daily", PhoneIntents.Owner("ما هو الطقس اليوم؟")))
    }

    @Test fun anUnattendedDailyRunCannotActOnThePhone() = kotlinx.coroutines.runBlocking {
        kotlinx.coroutines.withContext(PhoneIntents.Owner("كل يوم الساعة 8 ذكرني بالدوا") + PhoneIntents.Unattended) {
            assertFalse(PhoneIntents.allowed("remind_at"))
            assertFalse(PhoneIntents.allowed("set_alarm"))
        }
        kotlinx.coroutines.withContext(PhoneIntents.Owner("ذكرني بكرا الساعة 9")) {
            assertTrue(PhoneIntents.allowed("remind_at")) }
    }
}
