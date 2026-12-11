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
    @Test fun arabicUsesLocalizedRiskLevels() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-LB"))
            assertEquals("منخفض", riskLabel(ModuleRisk.LOW))
            assertEquals("متوسط", riskLabel(ModuleRisk.MEDIUM))
            assertEquals("مرتفع", riskLabel(ModuleRisk.HIGH))
        } finally {
            java.util.Locale.setDefault(old)
        }
    }
}
