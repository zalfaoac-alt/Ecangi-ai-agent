package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.junit.Assert.*
import org.junit.Test

class PredictiveRuntimeTest {
    @Test fun sourceGenerationChangesAndStopResumeInvalidateTheWholeLease() {
        val consent = PredictiveConsent("a", true, true, true)
        val enabled = ModuleRegistry.OperationGeneration(3, 0)
        val generations = mapOf(PredictiveModule.ID to enabled, "composio" to enabled, "radar" to enabled)
        val lease = PredictiveLease(consent, generations)
        assertTrue(lease.matches(consent) { generations[it] })
        assertFalse(lease.matches(consent.copy(token = "b")) { generations[it] })
        assertFalse(lease.matches(consent) { if (it == "composio") null else generations[it] })
        assertFalse(lease.matches(consent) { if (it == "radar") ModuleRegistry.OperationGeneration(5, 0) else generations[it] })
        assertFalse(lease.matches(consent) { ModuleRegistry.OperationGeneration(3, 2) })
    }
}
