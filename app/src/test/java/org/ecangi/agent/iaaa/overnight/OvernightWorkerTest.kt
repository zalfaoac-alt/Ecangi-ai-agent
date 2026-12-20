package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

class OvernightWorkerTest {
    private val now = Instant.parse("2026-12-20T01:00:00Z")

    @Test fun aWaitIsNeverNegative() {
        assertEquals(0L, OvernightWorker.delayMillis(now, now.minusSeconds(60)))
        assertEquals(0L, OvernightWorker.delayMillis(now, now))
        assertEquals(90_000L, OvernightWorker.delayMillis(now, now.plusSeconds(90)))
    }

    @Test fun onlyTheOwnersBudgetMakesAStepWaitInsteadOfFailing() {
        assertTrue(OvernightWorker.waitsForBudget(SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "budget reached")))
        assertFalse(OvernightWorker.waitsForBudget(IOException("HTTP 500")))
        assertFalse(OvernightWorker.waitsForBudget(IllegalStateException("unverified_claim")))
    }

    @Test fun theClosingRunIsMarkedApartFromTheStepChain() {
        assertNotEquals(OvernightWorker.MODE, OvernightWorker.CLOSE)
        assertEquals("close", OvernightWorker.CLOSE)
    }
}
