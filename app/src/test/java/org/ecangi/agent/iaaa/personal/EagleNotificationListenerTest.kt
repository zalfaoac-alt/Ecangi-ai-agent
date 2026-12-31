package org.ecangi.agent.iaaa.personal

import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleNotificationListenerTest {
    @Test fun switchedOffKeepsNothingAndForgetsWhatWasCollected() {
        fun row(id: String, on: Boolean) = ModuleRegistry.Row(id, "", "", ModuleRisk.LOW, emptyList(), on)
        assertTrue(EagleNotificationListener.switchedOff(listOf(row(PersonalModule.ID, false))))
        assertFalse(EagleNotificationListener.switchedOff(listOf(row(PersonalModule.ID, true), row("other", false))))
        assertFalse("not decided yet: the app has not opened", EagleNotificationListener.switchedOff(null))
        EagleNotificationListener.remember("com.whatsapp", "WhatsApp", "Sami", "see you at 7", 1)
        EagleNotificationListener.clear()   // exactly what PersonalModule.stop() does
        assertEquals(0, EagleNotificationListener.recent(10).length())
    }

    @Test fun aNotificationArrivingWhileItIsSwitchedOffIsNotKeptBehindTheClearing() {
        EagleNotificationListener.clear()
        EagleNotificationListener.remember("com.whatsapp", "WhatsApp", "Sami", "late", 1, "k") { true }
        assertEquals(0, EagleNotificationListener.recent(10).length())
        // It is on when the listener looks: the switch-off then waits for the lock and clears what was added.
        var clearing: Thread? = null
        EagleNotificationListener.remember("com.whatsapp", "WhatsApp", "Sami", "late", 1, "k") {
            clearing = Thread { EagleNotificationListener.clear() }.also { it.start() }
            false
        }
        clearing!!.join()
        assertEquals(0, EagleNotificationListener.recent(10).length())
    }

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
