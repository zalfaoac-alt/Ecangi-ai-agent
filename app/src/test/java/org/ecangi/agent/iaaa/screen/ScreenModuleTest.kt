package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenModuleTest {
    @Test fun moduleIdIsStable() = assertEquals("screen", ScreenModule.ID)

    @Test fun aReconnectingServiceNeverReversesHisChoice() {
        val dir = java.nio.file.Files.createTempDirectory("screen-module").toFile()
        val phone = org.ecangi.agent.iaaa.deepmemory.FakePhone(dir)
        fun open() = ModuleRegistry(java.io.File(dir, "states.json"), ModuleAuditLog(java.io.File(dir, "audit.jsonl")))
            .also { it.register(ScreenModule(phone)) }
        val first = open()
        ScreenModule.serviceConnected(first)
        assertTrue("Android's own switch is his consent while he has not decided", first.isEnabled(ScreenModule.ID))
        first.setEnabled(ScreenModule.ID, false)
        ScreenModule.serviceConnected(first)
        assertFalse(first.isEnabled(ScreenModule.ID)); assertTrue(ScreenPolicy.moduleOff.get())
        val restarted = open()
        ScreenModule.serviceConnected(restarted)
        assertFalse(restarted.isEnabled(ScreenModule.ID))
        assertTrue(restarted.setEnabled(ScreenModule.ID, true, confirmed = true))
        restarted.stopAll()
        ScreenModule.serviceConnected(restarted)
        assertFalse(restarted.isEnabled(ScreenModule.ID))
        ScreenPolicy.moduleOff.set(false)
    }
}
