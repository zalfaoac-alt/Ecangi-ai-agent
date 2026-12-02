package org.ecangi.agent.voice.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryExemptionTest {
    @Test fun asksOnceWhenNotExempt() = assertTrue(BatteryExemption.shouldAsk(ignoringOptimizations = false, alreadyAsked = false))
    @Test fun neverAsksAgainAfterFirstPrompt() = assertFalse(BatteryExemption.shouldAsk(false, alreadyAsked = true))
    @Test fun neverAsksWhenAlreadyExempt() = assertFalse(BatteryExemption.shouldAsk(ignoringOptimizations = true, alreadyAsked = false))
}
