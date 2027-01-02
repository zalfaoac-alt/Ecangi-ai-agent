package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModulesScreenTest {
    @Test fun mediumAndHighMustShowConfirmation() {
        assertFalse(needsModuleConfirmation(ModuleRisk.LOW))
        assertTrue(needsModuleConfirmation(ModuleRisk.MEDIUM))
        assertTrue(needsModuleConfirmation(ModuleRisk.HIGH))
    }
    @Test fun screenUsesExplicitRiskLabels() {
        val labels = listOf(ModuleRisk.LOW, ModuleRisk.MEDIUM, ModuleRisk.HIGH)
        assertEquals(listOf("Low", "Medium", "High"), speaking("en") { labels.map(::riskLabel) })
        assertEquals(listOf("Faible", "Moyen", "Élevé"), speaking("fr") { labels.map(::riskLabel) })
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
    @Test fun arabicDescriptionsAndPermissionsAreLocalizedInThePresentationLayer() {
        val original = "Discover app tools and prepare a connection for the owner."
        speaking("ar") {
            assertEquals("يعثر على أدوات التطبيقات ويجهّز لك رابط الربط بها.", moduleDescription("composio", original))
            assertEquals("قراءة الصور", modulePermission("android.permission.READ_MEDIA_IMAGES"))
            assertEquals("قراءة التقويم", modulePermission("android.permission.READ_CALENDAR"))
        }
        speaking("en") {
            assertEquals("Finds tools of your apps and prepares the link to connect them.",
                moduleDescription("composio", original))
            assertEquals("Read the photos", modulePermission("android.permission.READ_MEDIA_IMAGES"))
        }
        assertEquals("a module without a line shows its own description", original,
            moduleDescription("other", original))
    }
}
