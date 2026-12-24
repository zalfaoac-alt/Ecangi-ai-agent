package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLauncherAliasTest {
    private val apps = listOf("Clock" to "com.clock", "Photos" to "com.photos", "Calculator" to "com.calc",
        "Settings" to "com.settings", "OMT Wallet" to "com.omt.pay")

    @Test fun anArabicOrFrenchNameFindsTheEnglishLabelledApp() {
        assertEquals("com.photos", AppLauncher.best(apps, "الصور")?.second)
        assertEquals("com.clock", AppLauncher.best(apps, "الساعة")?.second)
        assertEquals("com.calc", AppLauncher.best(apps, "تطبيق الحاسبة")?.second)
        assertEquals("com.settings", AppLauncher.best(apps, "paramètres")?.second)
    }

    @Test fun anEnglishNameKeepsMatchingAndUnknownNamesFindNothing() {
        assertEquals("com.clock", AppLauncher.best(apps, "clock")?.second)
        assertNull(AppLauncher.best(apps, "تطبيق غير موجود"))
        assertNull(AppLauncher.best(apps, "   "))
    }

    @Test fun aMoneyAppIsStillFoundByNameSoThePolicyCanRefuseItExplicitly() {
        assertEquals("com.omt.pay", AppLauncher.best(apps, "omt")?.second)
    }
}
