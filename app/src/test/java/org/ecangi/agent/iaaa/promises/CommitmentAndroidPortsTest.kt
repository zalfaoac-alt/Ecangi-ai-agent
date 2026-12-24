package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentAndroidPortsTest {
    @Test fun phoneOnlyModeAndTheBudgetCloseTheModelForAnHonestReason() {
        assertNull(CommitmentAndroidPorts.refusal(phoneOnly = false, budgetReached = false))
        assertEquals(SourceOutcome.UNAVAILABLE, CommitmentAndroidPorts.refusal(phoneOnly = true, budgetReached = true))
        assertEquals(SourceOutcome.NO_BUDGET, CommitmentAndroidPorts.refusal(phoneOnly = false, budgetReached = true))
    }

    @Test fun onlyATextTheProviderRefusesIsSetAside() {
        assertTrue(CommitmentAndroidPorts.refused("DeepSeek HTTP 400: Content Exists Risk"))
        listOf("DeepSeek HTTP 401", "DeepSeek HTTP 429", "DeepSeek HTTP 503", "timeout").forEach {
            assertFalse(CommitmentAndroidPorts.refused(it))
        }
    }
}
