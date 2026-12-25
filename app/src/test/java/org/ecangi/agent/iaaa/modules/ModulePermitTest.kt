package org.ecangi.agent.iaaa.modules

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModulePermitTest {
    private val dir = Files.createTempDirectory("module-permit").toFile()
    private val registry = ModuleRegistry(File(dir, "states.json"), ModuleAuditLog(File(dir, "audit.jsonl")))

    private class Work : AgentModule {
        override val id = "work"
        override val name = id
        override val description = id
        override val risk = ModuleRisk.LOW
        override val androidPermissions = emptyList<String>()
        override val tools = emptyList<NativeTool>()
        override val toolPermissions = emptyMap<String, ToolPermission>()
        override fun start() = Unit
        override fun stop() = Unit
    }

    private fun take() = ModulePermit.take(registry, "work")

    @Test fun thereIsNoneWhileTheModuleIsOff() {
        assertNull("unknown", take())
        registry.register(Work())
        assertNull(take())
        registry.setEnabled("work", true)
        assertNotNull(take())
        registry.stopAll()
        assertNull(take())
    }

    @Test fun offAndOnAgainEndsTheWorkThatHadBegun() {
        registry.register(Work()); registry.setEnabled("work", true)
        val permit = checkNotNull(take())
        assertTrue(permit.holds() && permit.switchedOn())
        registry.setEnabled("work", false)
        assertFalse(permit.holds() || permit.switchedOn())
        registry.setEnabled("work", true)
        assertFalse(permit.holds() || permit.switchedOn())
        assertTrue(checkNotNull(take()).holds())
    }

    @Test fun hisStopEndsItToo() {
        registry.register(Work()); registry.setEnabled("work", true)
        val permit = checkNotNull(take())
        registry.invalidateForStop()
        assertFalse(permit.holds())
        assertTrue("the module itself is still on", permit.switchedOn())
    }
}
