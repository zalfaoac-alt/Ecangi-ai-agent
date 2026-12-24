package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommitmentAndroidPortsTest {
    @Test fun phoneOnlyModeAndTheBudgetCloseTheModelForAnHonestReason() {
        assertNull(CommitmentAndroidPorts.refusal(phoneOnly = false, budgetReached = false))
        assertEquals(SourceOutcome.UNAVAILABLE, CommitmentAndroidPorts.refusal(phoneOnly = true, budgetReached = true))
        assertEquals(SourceOutcome.NO_BUDGET, CommitmentAndroidPorts.refusal(phoneOnly = false, budgetReached = true))
    }
}
