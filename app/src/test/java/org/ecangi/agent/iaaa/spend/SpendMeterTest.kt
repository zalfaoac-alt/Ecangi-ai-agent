package org.ecangi.agent.iaaa.spend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SpendMeterTest {
    private val offPeak = Instant.parse("2026-12-12T12:00:00Z")   // Saturday
    private val peak = Instant.parse("2026-12-11T07:30:00Z")      // Friday 07:30 UTC

    @Test fun peakHoursFollowTheOfficialUtcWindowsOnWeekdaysOnly() {
        assertTrue(SpendMeter.isPeak(peak))
        assertTrue(SpendMeter.isPeak(Instant.parse("2026-12-11T01:00:00Z")))
        assertFalse(SpendMeter.isPeak(Instant.parse("2026-12-11T04:00:00Z")))
        assertFalse(SpendMeter.isPeak(Instant.parse("2026-12-11T10:00:00Z")))
        assertFalse(SpendMeter.isPeak(Instant.parse("2026-12-12T07:00:00Z")))
    }

    @Test fun costSeparatesCacheHitMissAndOutputPerModelAndPeriod() {
        // 1M input of which 800k cached, 100k output, flash off-peak: 0.8*0.003 + 0.2*0.15 + 0.1*0.60 = 0.0924 USD
        assertEquals(92_400L, SpendMeter.costMicros("deepseek-flash", offPeak, 1_000_000, 800_000, 100_000))
        // same tokens on v4-pro at peak: 0.8*0.044 + 0.2*1.32 + 0.1*3.96 = 0.6952 USD
        assertEquals(695_200L, SpendMeter.costMicros("deepseek-v4-pro", peak, 1_000_000, 800_000, 100_000))
    }

    @Test fun unknownModelIsUnavailableNeverFree() {
        assertNull(SpendMeter.costMicros("some-new-model", offPeak, 10, 0, 10))
        assertNull(SpendMeter.reportedMicros("0.5", "EUR"))
        assertNull(SpendMeter.reportedMicros("abc", "USD"))
        assertEquals(12_300L, SpendMeter.reportedMicros("0.0123", "USD"))
    }

    @Test fun noBudgetNeverBlocksAndAReachedBudgetDoes() {
        assertFalse(SpendMeter.Status(day = 5_000_000, month = 90_000_000, unknownToday = false, budget = null).reached)
        assertFalse(SpendMeter.Status(0, 19_999_999, false, 20_000_000).reached)
        assertTrue(SpendMeter.Status(0, 20_000_000, false, 20_000_000).reached)
        assertEquals("$20.00", SpendMeter.usd(20_000_000))
        assertEquals("$0.0032", SpendMeter.usd(3_200))
        assertEquals("$0.01", SpendMeter.usd(10_000))
        assertEquals("$0.00", SpendMeter.usd(0))
    }

    @Test fun aTypoNeverRemovesTheBudgetAndOnlyKnownModelsArePriced() {   // GPT SPM-06, SPM-03
        assertEquals(true to null, SpendMeter.parseBudget("  "))
        assertEquals(true to 20.0, SpendMeter.parseBudget("20"))
        assertEquals(true to 12.5, SpendMeter.parseBudget("12,5"))
        assertEquals(true to 7.5, SpendMeter.parseBudget("٧٫٥"))
        assertEquals(true to 3.0, SpendMeter.parseBudget("$3"))
        assertEquals(false to null, SpendMeter.parseBudget("NaN"))
        assertEquals(false to null, SpendMeter.parseBudget("2o"))
        assertEquals(false to null, SpendMeter.parseBudget("-3"))
        assertNull(SpendMeter.family("deepseek-v5-pro-preview"))
        assertEquals("pro", SpendMeter.family("deepseek-v4-pro"))
        assertEquals("flash", SpendMeter.family("DeepSeek-Flash"))
    }

    /** Dot S2-03: a sign alone is not a request to remove his budget. */
    @Test fun aSignWithoutANumberChangesNothing() {
        listOf("$", " $ ", "$$", "-", "$-1", "abc", ".", "$ .").forEach {
            assertEquals(it, false to null, SpendMeter.parseBudget(it)) }
        listOf("", "  ").forEach { assertEquals(true to null, SpendMeter.parseBudget(it)) }
        listOf("$5", "5", "$ 5,0", "٥").forEach { assertEquals(it, true to 5.0, SpendMeter.parseBudget(it)) }
    }
}
