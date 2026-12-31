package org.ecangi.agent.iaaa.spend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GeminiMeterTest {
    @Test fun withoutHisBudgetOrAfterACostNobodyKnowsNothingIsSent() {
        var status = SpendMeter.Status(0, 0, false, null)
        val meter = GeminiMeter({ status }, { }) { "told" }
        fun stopped() = runCatching { meter.before() }.exceptionOrNull() is SpendMeter.BudgetReached
        org.junit.Assert.assertTrue(stopped())
        status = status.copy(budget = 100L)
        org.junit.Assert.assertFalse(stopped())
        status = status.copy(unknownMonth = true)
        org.junit.Assert.assertTrue(stopped())
    }

    private val reply = """{"modelVersion":"gemini-3.6-flash","usageMetadata":{"promptTokenCount":1000000,
        "candidatesTokenCount":100000,"thoughtsTokenCount":100000}}"""

    @Test fun thinkingIsCountedAsOutput() =
        assertEquals(3_000_000L, GeminiMeter.costMicros("gemini-flash-latest", reply))

    @Test fun anUnknownModelOrMissingCountsAreUnknownNotFree() {
        assertNull(GeminiMeter.costMicros("gemini-flash-lite-latest", """{"usageMetadata":{"promptTokenCount":5}}"""))
        assertNull(GeminiMeter.costMicros("gemini-3.6-flash", "{}"))
        assertNull(GeminiMeter.costMicros("gemini-3.6-flash", "broken"))
        assertEquals(15L, GeminiMeter.costMicros("gemini-3.6-flash", """{"usageMetadata":{"promptTokenCount":10}}"""))
    }

    @Test fun aReachedBudgetStopsTheCallAndCostsAreRecorded() {
        val costs = mutableListOf<Long?>()
        var month = 0L
        val meter = GeminiMeter({ SpendMeter.Status(0, month, false, 100L) }, { costs += it }) { "reached" }
        meter.before()
        meter.after("gemini-3.6-flash", reply)
        month = 100L
        assertEquals("reached", assertThrows(SpendMeter.BudgetReached::class.java) { meter.before() }.message)
        assertEquals(listOf<Long?>(3_000_000L), costs)
    }
}
