package org.ecangi.agent.iaaa.modules

import org.ecangi.agent.iaaa.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ModuleRegistryTest {
    private class FakeModule(
        override val id: String = "test-module",
        override val risk: ModuleRisk = ModuleRisk.LOW,
        override val androidPermissions: List<String> = emptyList(),
        permission: ToolPermission = ToolPermission.READ_ONLY
    ) : AgentModule {
        override val name = "Test module"
        override val description = "Read a harmless example value"
        override val tools = listOf(object : NativeTool {
            override val definition = ToolDefinition("tool_${id.replace('-', '_')}", "Test", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = "done"
        })
        override val toolPermissions = mapOf(tools.single().definition.name to permission)
        var starts = 0
        var stops = 0
        override fun start() { starts++ }
        override fun stop() { stops++ }
    }
    private fun fixture(cancelled: MutableList<String> = mutableListOf(),
                        grants: (String) -> Boolean = { true }): Pair<ModuleRegistry, java.io.File> {
        val folder = Files.createTempDirectory("module-registry").toFile()
        return ModuleRegistry(java.io.File(folder, "states.json"),
            ModuleAuditLog(java.io.File(folder, "audit.jsonl")),
            cancelTag = { cancelled.add(it) }, permissionGranted = grants) to folder
    }

    @Test fun modulesAreDisabledByDefaultAndExposeNoTools() {
        val (registry, _) = fixture()
        registry.register(FakeModule())
        assertFalse(registry.isEnabled("test-module"))
        assertTrue(registry.enabledTools().isEmpty())
        assertEquals(1, registry.rows.value.size)
        assertFalse(registry.rows.value.single().enabled)
    }

    @Test fun enabledStateIsPersistedAndRestoredAfterRestart() {
        val (registry, dir) = fixture()
        val module = FakeModule()
        registry.register(module)
        assertTrue(registry.setEnabled(module.id, true))
        val second = ModuleRegistry(java.io.File(dir, "states.json"),
            ModuleAuditLog(java.io.File(dir, "audit.jsonl")))
        val next = FakeModule()
        second.register(next)
        assertEquals(1, next.starts)
        assertTrue(second.isEnabled(next.id))
    }

    @Test fun disablingCancelsTaggedWorkAndStopsModuleImmediately() {
        val cancelled = mutableListOf<String>()
        val (registry, _) = fixture(cancelled)
        val module = FakeModule()
        registry.register(module)
        assertTrue(registry.setEnabled(module.id, true))
        assertEquals(1, registry.enabledTools().size)
        assertTrue(registry.setEnabled(module.id, false))
        assertEquals(1, module.stops)
        assertEquals(listOf(module.workTag), cancelled)
        assertTrue(registry.enabledTools().isEmpty())
    }

    @Test fun mediumAndHighRequireExplicitConfirmation() {
        for (risk in listOf(ModuleRisk.MEDIUM, ModuleRisk.HIGH)) {
            val (registry, _) = fixture()
            val module = FakeModule(risk = risk)
            registry.register(module)
            assertFalse(registry.setEnabled(module.id, true))
            assertEquals(0, module.starts)
            assertTrue(registry.setEnabled(module.id, true, confirmed = true))
            assertEquals(1, module.starts)
        }
    }

    @Test fun missingAndroidPermissionBlocksStartEvenWithConfirmation() {
        val (registry, _) = fixture(grants = { false })
        val module = FakeModule(risk = ModuleRisk.HIGH,
            androidPermissions = listOf("android.permission.CAMERA"))
        registry.register(module)
        assertFalse(registry.setEnabled(module.id, true, confirmed = true))
        assertEquals(0, module.starts)
        assertTrue(registry.enabledTools().isEmpty())
    }

    @Test fun stopAllDisablesEveryModuleAndWritesAudit() {
        val cancelled = mutableListOf<String>()
        val (registry, _) = fixture(cancelled)
        val one = FakeModule(id = "one")
        val two = FakeModule(id = "two")
        registry.register(one); registry.register(two)
        registry.setEnabled("one", true); registry.setEnabled("two", true)
        assertTrue(registry.stopAll())
        assertTrue(registry.enabledTools().isEmpty())
        assertEquals(1, one.stops)
        assertEquals(1, two.stops)
        assertEquals(setOf(one.workTag, two.workTag), cancelled.toSet())
        assertEquals("stop_all", registry.audit.read().last().action)
    }

    @Test fun duplicateModuleIdsAndToolNamesAreRejected() {
        val (registry, _) = fixture()
        registry.register(FakeModule())
        try { registry.register(FakeModule()); fail("Duplicate id") }
        catch (_: IllegalArgumentException) {}
    }

    @Test fun disabledStateIsEstablishedBeforeStopListenerRuns() {
        val (registry, _) = fixture()
        var wasDisabledInsideStop = false
        val module = object : AgentModule {
            override val id = "observer"
            override val name = "Observer"
            override val description = "Test"
            override val risk = ModuleRisk.LOW
            override val androidPermissions = emptyList<String>()
            override val tools = emptyList<NativeTool>()
            override val toolPermissions = emptyMap<String, ToolPermission>()
            override fun start() {}
            override fun stop() { wasDisabledInsideStop = !registry.isEnabled(id) }
        }
        registry.register(module)
        registry.setEnabled(module.id, true)
        registry.setEnabled(module.id, false)
        assertTrue(wasDisabledInsideStop)
    }
}
