package org.ecangi.agent.iaaa.spend

import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class SpendMeterStoreBoundTest {
    private val prefs = FakePreferences()
    private val at = Instant.parse("2026-12-25T10:00:00Z")
    private val today = LocalDate.of(2026, 12, 25)
    private fun store() = SpendMeter.Store(prefs, ZoneOffset.UTC)
    private fun status(day: LocalDate = today) = store().status("deepseek", day)

    @Test fun lostRepliesAddUpAndCountAgainstTheBudgetAlsoAfterARestart() {
        store().setBudget("deepseek", 1.0)
        store().record("deepseek", at, 400_000)
        repeat(2) { store().record("deepseek", at, null, atMost = 250_000) }
        assertEquals(500_000L, status().atMost)
        assertTrue(status().unknownMonth); assertFalse(status().beyondCounting); assertFalse(status().reached)
        store().record("deepseek", at, null, atMost = 100_000)
        assertTrue(status().reached)
        assertFalse("a new month begins at nothing", status(LocalDate.of(2027, 1, 1)).reached)
    }

    @Test fun oneReplyWithoutABoundLeavesTheMonthWithoutOne() {
        store().setBudget("deepseek", 1.0)
        store().record("deepseek", at, null)
        store().record("deepseek", at, null, atMost = 5)
        assertNull(status().atMost); assertTrue(status().beyondCounting)
    }

    @Test fun anUnknownCostOfAnEarlierVersionHasNoBound() {
        store().setBudget("deepseek", 1.0)
        prefs.edit().putBoolean("deepseek:unknown:2026-12", true).commit()
        store().record("deepseek", at, null, atMost = 5)
        assertTrue(status().beyondCounting)
    }
}
