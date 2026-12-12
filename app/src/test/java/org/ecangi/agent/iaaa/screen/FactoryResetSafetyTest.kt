package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FactoryResetSafetyTest {
    private val settings = "com.android.settings"

    @Test fun onlyStructuralIdentifiersFromTrustedSettingsHaveMeaning() {
        assertTrue(FactoryResetSafety.resetComponent(settings, "$settings.Settings\$FactoryResetActivity"))
        assertTrue(FactoryResetSafety.resetComponent(settings, "$settings.Settings\$FactoryResetConfirmActivity"))
        assertTrue(FactoryResetSafety.resetMarker(settings, "$settings:id/main_clear_scrollview"))
        assertTrue(FactoryResetSafety.resetMarker(settings, "$settings:id/execute_master_clear"))
        assertTrue(FactoryResetSafety.unclassifiedWizard(settings, "$settings:id/setup_wizard_layout"))
        assertFalse(FactoryResetSafety.resetMarker(settings, "com.example:id/execute_master_clear"))
        assertFalse(FactoryResetSafety.resetMarker(settings, "Erase all data"))
        assertFalse(FactoryResetSafety.resetComponent(settings, "com.example.Settings\$FactoryResetActivity"))
        assertFalse(FactoryResetSafety.resetComponent(settings, "$settings.Settings"))
        assertFalse(FactoryResetSafety.unclassifiedWizard(settings, "$settings:id/settings_homepage_container"))
    }

    @Test fun liveResetAndUncheckableSettingsStateAreDeniedButOrdinarySettingsStillWorks() {
        val states = FactoryResetSafety.Inspection.entries
        for (state in states) {
            assertFalse(FactoryResetSafety.screenAllowed(null, settings, state))
            assertFalse(FactoryResetSafety.screenAllowed("", settings, state))
            org.junit.Assert.assertEquals(state != FactoryResetSafety.Inspection.PROTECTED,
                FactoryResetSafety.screenAllowed("com.example.photos", settings, state))
            org.junit.Assert.assertEquals(state == FactoryResetSafety.Inspection.ORDINARY,
                FactoryResetSafety.screenAllowed(settings, settings, state))
        }
    }

    @Test fun forbiddenLaunchChecksAreIndependentOfAnyApprovalAndDoNotBlockOrdinarySettings() {
        for (action in listOf("android.intent.action.FACTORY_RESET", "android.intent.action.MASTER_CLEAR",
            "com.android.settings.action.FACTORY_RESET")) {
            assertTrue(FactoryResetSafety.directLaunch(action, null, null, null, settings))
        }
        assertTrue(FactoryResetSafety.directLaunch("android.intent.action.MAIN", settings,
            "$settings.Settings\$FactoryResetConfirmActivity", null, settings))
        assertTrue(FactoryResetSafety.directLaunch("android.intent.action.MAIN", settings,
            "$settings.SubSettings", "$settings.MainClearConfirm", settings))
        assertFalse(FactoryResetSafety.directLaunch("android.settings.SETTINGS", settings,
            "$settings.Settings", null, settings))
        assertFalse(FactoryResetSafety.directLaunch("android.intent.action.MAIN", "com.example",
            "com.example.Settings\$FactoryResetActivity", null, settings))
    }
}
