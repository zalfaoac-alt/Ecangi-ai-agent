package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.junit.Assert.*
import org.junit.Test

class ModulesScreenTest {
    @Test fun mediumAndHighMustShowConfirmation() {
        assertFalse(needsModuleConfirmation(ModuleRisk.LOW))
        assertTrue(needsModuleConfirmation(ModuleRisk.MEDIUM))
        assertTrue(needsModuleConfirmation(ModuleRisk.HIGH))
    }
    @Test fun screenUsesExplicitRiskLabels() {
        assertEquals("LOW", riskLabel(ModuleRisk.LOW))
        assertEquals("MEDIUM", riskLabel(ModuleRisk.MEDIUM))
        assertEquals("HIGH", riskLabel(ModuleRisk.HIGH))
    }

    @Test fun onlyMissingPermissionsAreAskedFor() {
        assertEquals(listOf("b"), missingPermissions(listOf("a", "b")) { it == "a" })
    }
}
