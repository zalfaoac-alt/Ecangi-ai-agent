package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseReminderHistoryTest {
    @Test fun onlyCanonicalMinutesAndAnUncertainOrValidRegistrationIdArePersistable() {
        val minute = "2035-04-05T10:30"
        assertTrue(PromiseReminderHistory.valid(mapOf(minute to "")))
        assertTrue(PromiseReminderHistory.valid(mapOf(minute to "1234abcd")))
        assertFalse(PromiseReminderHistory.valid(mapOf(minute to "arbitrary")))
        assertFalse(PromiseReminderHistory.valid(mapOf("2035-04-05T10:30:01" to "")))
        assertFalse(PromiseReminderHistory.valid(mapOf("2035-04-05T10:30Z" to "")))
    }
}
