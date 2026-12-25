package org.ecangi.agent.iaaa.spend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SpendBoundTest {
    @Test fun theBoundIsNeverBelowARealReply() {
        val bytes = "Bonjour, une question de longueur ordinaire. ".repeat(100).toByteArray().size.toLong()
        for (model in listOf("deepseek-flash", "deepseek-v4-pro")) {
            val bound = checkNotNull(SpendBound.of(model, bytes, 8192)).micros
            for (hour in 0..23) {
                val at = Instant.parse("2026-12-14T00:00:00Z").plusSeconds(hour * 3600L)
                assertTrue(checkNotNull(SpendMeter.costMicros(model, at, bytes, 0, 8192)) <= bound)
            }
        }
        assertNull("a model without a price has no bound", SpendBound.of("mystery", bytes, 8192))
    }

    @Test fun whatIsOnItsWayCountsUntilItArrivesAndOnlyOnce() {
        val flight = SpendInFlight()
        val seen = mutableListOf<Long>()
        val first = flight.enter(SpendBound(30)) { others, _ -> seen += others }
        val second = flight.enter(null) { others, _ -> seen += others }
        first(); first(); second()
        flight.enter(SpendBound(5)) { others, _ -> seen += others }
        assertTrue(runCatching { flight.enter(SpendBound(7)) { _, _ -> error("refused") } }.isFailure)
        flight.enter(null) { others, _ -> seen += others }
        assertEquals("a refused one is not on its way", listOf(0L, 30L, 0L, 5L), seen)
    }

    @Test fun theRefusalAlsoSeesTheRequestsOwnBound() {
        val own = mutableListOf<Long?>()
        val flight = SpendInFlight()
        flight.enter(SpendBound(12)) { _, mine -> own += mine }
        flight.enter(null) { _, mine -> own += mine }
        assertEquals(listOf<Long?>(12L, null), own)
    }
}
