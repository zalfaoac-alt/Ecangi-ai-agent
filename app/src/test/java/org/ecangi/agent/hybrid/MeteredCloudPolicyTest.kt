package org.ecangi.agent.hybrid

import org.junit.Assert.*
import org.junit.Test

class MeteredCloudPolicyTest {
    @Test fun onlyThreeExplicitMeteredProvidersAreEligible() {
        assertTrue(MeteredCloudPolicy.eligible(CloudService.GEMINI))
        assertTrue(MeteredCloudPolicy.eligible(CloudService.DEEPSEEK))
        assertTrue(MeteredCloudPolicy.eligible(CloudService.OPENAI))
        assertFalse(MeteredCloudPolicy.eligible(CloudService.GROQ_FREE))
        assertFalse(MeteredCloudPolicy.eligible(CloudService.OPENROUTER_FREE))
    }
    @Test fun dailyCallLimitsAreBounded() {
        assertFalse(MeteredCloudPolicy.validDailyCalls(0))
        assertTrue(MeteredCloudPolicy.validDailyCalls(1))
        assertTrue(MeteredCloudPolicy.validDailyCalls(50))
        assertFalse(MeteredCloudPolicy.validDailyCalls(51))
    }
}
