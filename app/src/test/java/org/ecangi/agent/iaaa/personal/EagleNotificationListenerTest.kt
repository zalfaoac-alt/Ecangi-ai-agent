package org.ecangi.agent.iaaa.personal

import org.junit.Assert.assertEquals
import org.junit.Test

class EagleNotificationListenerTest {
    @Test fun codesAndBankAppsAreDroppedOthersKeptNewestFirst() {
        EagleNotificationListener.remember("com.whatsapp", "WhatsApp", "Sami", "see you at 7", 1)
        EagleNotificationListener.remember("com.whish.money", "Whish", "Payment", "received 50$", 2)
        EagleNotificationListener.remember("com.google.android.gm", "Gmail", "Bank", "Your code is 123456", 3)
        EagleNotificationListener.remember("com.facebook.katana", "Facebook", "Rana", "liked your post", 4)
        val r = EagleNotificationListener.recent(10)
        assertEquals(listOf("Facebook", "WhatsApp"), (0 until r.length()).map {
            r.getJSONObject(it).getString("app") }.take(2))
    }

    private fun arrives(key: String) = EagleNotificationListener.whileKept {
        EagleNotificationListener.remember("com.example.notes", "Notes", "Private note", "synthetic $key", 1, key)
    }

    @Test fun nothingIsKeptWhileThePersonalModuleIsOff() {
        val phone = org.ecangi.agent.iaaa.deepmemory.FakePhone(
            java.nio.file.Files.createTempDirectory("listen").toFile())
        val module = PersonalModule(phone)
        EagleNotificationListener.clear()
        module.start()
        arrives("before")
        assertEquals(1, EagleNotificationListener.recent(10).length())
        module.stop()
        assertEquals("what was kept goes at once", 0, EagleNotificationListener.recent(10).length())
        arrives("meanwhile")
        assertEquals(0, EagleNotificationListener.recent(10).length())
        module.start()
        assertEquals("what arrived meanwhile is not shown later", 0, EagleNotificationListener.recent(10).length())
        arrives("after")
        assertEquals(1, EagleNotificationListener.recent(10).length())
        module.stop()
    }
}
