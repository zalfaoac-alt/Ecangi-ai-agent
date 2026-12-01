package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LiveRetryPolicyTest {
    @Test fun reconnectsAfterUnexpectedEndAndBoundsRepeatedFailures() {
        assertEquals(750L, LiveRetryPolicy.delayMs(1, true))
        assertEquals(2000L, LiveRetryPolicy.delayMs(2, true))
        assertEquals(5000L, LiveRetryPolicy.delayMs(3, true))
        assertNull(LiveRetryPolicy.delayMs(4, true))
    }
    @Test fun ownerStopAlwaysWinsAndHealthySessionResetsBudget() {
        assertNull(LiveRetryPolicy.delayMs(1, false))
        assertEquals(1, LiveRetryPolicy.failures(3, 30000))
        assertEquals(4, LiveRetryPolicy.failures(3, 29999))
    }
}
