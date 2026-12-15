package org.ecangi.agent.cleanv2.live

import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.*
import org.junit.Test

class LiveVoiceControllerTest {
    @Test fun reachedOrIndeterminateOwnerBudgetNeverStartsGemini() {
        assertTrue(LiveVoiceController.blocksGemini(SpendMeter.Status(10, 10, false, 10)))
        assertTrue(LiveVoiceController.blocksGemini(SpendMeter.Status(0, 0, false, 10, true)))
        assertFalse(LiveVoiceController.blocksGemini(SpendMeter.Status(1, 1, false, 10)))
    }
}
