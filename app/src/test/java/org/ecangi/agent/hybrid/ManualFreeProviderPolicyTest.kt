package org.ecangi.agent.hybrid

import org.junit.Assert.*
import org.junit.Test

class ManualFreeProviderPolicyTest {
    @Test fun freeRouteIsPreciselyOneFixedZeroPriceRouter() {
        assertTrue(ManualFreeProviderPolicy.allowed(CloudService.OPENROUTER_FREE))
        assertEquals("openrouter/free",
            ManualFreeProviderPolicy.fixedModel(CloudService.OPENROUTER_FREE))
        assertEquals("openrouter/free",
            FreeEconomyPolicy.fixedFreeModel(CloudService.OPENROUTER_FREE))
    }
    @Test fun paidProvidersCannotRunOnManualFreeRoute() {
        (listOf(CloudService.DEEPSEEK, CloudService.GEMINI,
            CloudService.OPENAI, CloudService.GROQ_FREE)).forEach {
            assertFalse(ManualFreeProviderPolicy.allowed(it))
            assertThrows(IllegalArgumentException::class.java) {
                ManualFreeProviderPolicy.fixedModel(it)
            }
        }
    }
    @Test fun theFreeRouteIsNotMetered() {
        assertFalse(MeteredCloudPolicy.eligible(CloudService.OPENROUTER_FREE))
        assertTrue(HybridSettings.validModel("openrouter/free"))
    }
}
