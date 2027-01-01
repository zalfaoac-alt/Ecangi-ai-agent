package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AccessibilityContextLabelsTest {
    @Test fun accessSwitchesWithTheSameStateIdentifyDistinctAccounts() {
        assertNotEquals(accountUseLabel("Account A", "Allowed"), accountUseLabel("Account B", "Allowed"))
        assertEquals("Compte · Autorisé", accountUseLabel("Compte", "Autorisé"))
    }

    @Test fun identicalSoundStatesIdentifyDistinctNotificationTypes() {
        assertNotEquals(noticeSoundLabel("Reminder", "Silent"), noticeSoundLabel("Security", "Silent"))
        assertEquals("تذكير · صامت", noticeSoundLabel("تذكير", "صامت"))
    }
}
