package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class MirroredModelMeterTest {
    private val prefs = FakePreferences()
    private val at = Instant.parse("2026-12-25T10:00:00Z")
    private val day = at.atZone(ZoneOffset.UTC).toLocalDate()
    private val bound = 100L
    private val actual = 20L
    private val reports = mutableListOf<Long?>()
    private val primary = object : ModelMeter {
        override fun before() = Unit
        override fun after(micros: Long?) { reports += micros }
    }
    private fun store() = SpendMeter.Store(prefs, ZoneOffset.UTC)
    private fun meter() = MirroredModelMeter(primary, store(), listOf("profile", "quota", "profile"))

    @Test fun holdsExistInBothDistinctLedgersBeforeReturnAndSettlementIsNotDuplicated() {
        val ticket = meter().beginAttempt(bound, at)
        for (account in listOf("profile", "quota")) {
            val held = store().status(account, day)
            assertTrue(held.unknownMonth)
            assertEquals(bound, held.atMost)
        }
        ticket.settle(actual)
        assertEquals(listOf(actual), reports)
        for (account in listOf("profile", "quota")) {
            val settled = store().status(account, day)
            assertEquals(actual, settled.month)
            assertFalse(settled.unknownMonth)
        }
    }

    @Test fun definitelyUnsentReleaseDiffersFromAReplyWithUnknownCost() {
        meter().beginAttempt(bound, at).release()
        assertTrue(reports.isEmpty())
        for (account in listOf("profile", "quota")) {
            assertFalse(store().status(account, day).unknownMonth)
            assertEquals(0L, store().status(account, day).month)
        }
        meter().beginAttempt(bound, at).settle(null)
        assertEquals(listOf<Long?>(null), reports)
        for (account in listOf("profile", "quota")) {
            val unknown = store().status(account, day)
            assertTrue(unknown.unknownMonth)
            assertEquals(bound, unknown.atMost)
            assertEquals(0L, unknown.month)
        }
    }
}
