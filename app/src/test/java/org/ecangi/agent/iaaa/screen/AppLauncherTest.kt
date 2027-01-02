package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLauncherTest {
    private val apps = listOf("Photos" to "com.google.android.apps.photos", "Settings" to "com.android.settings",
        "Google Photos Scan" to "x.scan", "WhatsApp" to "com.whatsapp")

    @Test fun exactThenPrefixThenContains() {
        assertEquals("com.google.android.apps.photos", AppLauncher.best(apps, "photos")?.second)
        assertEquals("com.whatsapp", AppLauncher.best(apps, "whats")?.second)
        assertEquals("com.android.settings", AppLauncher.best(apps, "ttings")?.second)
        assertNull(AppLauncher.best(apps, "telegram"))
        assertNull(AppLauncher.best(apps, " "))
    }
}
