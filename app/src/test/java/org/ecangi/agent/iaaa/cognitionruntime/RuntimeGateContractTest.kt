package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.junit.Assert.*
import org.junit.Test

class RuntimeGateContractTest {
    @Test fun eachNewEngineHasAnExplicitAttendedGate() {
        listOf("advanced_reason", "controlled_improvement", "discovery_trial").forEach { tool ->
            assertNotNull(tool, ActionGate.categoryOf(tool))
            assertTrue(tool, ActionGate.decide(ActionGate.Request(tool, "owner question", "", true, false)).allowed)
            assertFalse(tool, ActionGate.decide(ActionGate.Request(tool, "", "", false, false)).allowed)
            assertFalse(tool, ActionGate.decide(ActionGate.Request(tool, "owner question", "", true, true)).allowed)
        }
    }

    @Test fun strictLocalForbidsExtraProviderReasoningButNotOfflineLabs() {
        assertTrue(StrictLocal.refuses("advanced_reason", true))
        assertFalse(StrictLocal.refuses("advanced_reason", false))
        assertFalse(StrictLocal.refuses("controlled_improvement", true))
        assertFalse(StrictLocal.refuses("discovery_trial", true))
    }
}
