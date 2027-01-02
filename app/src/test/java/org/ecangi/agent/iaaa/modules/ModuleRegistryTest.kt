package org.ecangi.agent.iaaa.modules

import org.ecangi.agent.iaaa.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

private const val LOCK_TEST_WAIT_SECONDS = 5L
private const val STOP_CALLBACK_WAIT_SECONDS = 2L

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

    @Test fun disableReenableAndGlobalStopInvalidateExistingOperationGeneration() {
        val (registry, _) = fixture()
        val module = FakeModule()
        registry.register(module)
        assertNull(registry.operationGeneration(module.id))
        assertTrue(registry.setEnabled(module.id, true))
        val old = requireNotNull(registry.operationGeneration(module.id))
        assertEquals(old, registry.operationGeneration(module.id))
        assertTrue(registry.setEnabled(module.id, false))
        assertNull(registry.operationGeneration(module.id))
        assertTrue(registry.setEnabled(module.id, true))
        val changed = requireNotNull(registry.operationGeneration(module.id))
        assertNotEquals(old, changed)
        registry.invalidateForStop()
        assertNotEquals(changed, registry.operationGeneration(module.id))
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

    private fun reopen(dir: java.io.File, grants: (String) ->
        Boolean = { true }) = ModuleRegistry(java.io.File(dir, "states.json"),
        ModuleAuditLog(java.io.File(dir, "audit.jsonl")), permissionGranted = grants)

    @Test fun firstInstallTurnsLowRiskDefaultsOn() {
        val (registry, _) = fixture()
        registry.register(FakeModule(id = "low")); registry.enableByDefault("low")
        assertTrue(registry.isEnabled("low"))
    }

    @Test fun theOwnersChoiceSurvivesRestartsAndDefaults() {
        val (registry, dir) = fixture()
        registry.register(FakeModule(id = "low")); registry.enableByDefault("low")
        registry.setEnabled("low", false)                       // owner switched it off
        val again = reopen(dir); again.register(FakeModule(id = "low")); again.enableByDefault("low")
        assertFalse(again.isEnabled("low"))
        again.setEnabled("low", true)                           // owner switched it on
        val third = reopen(dir); third.register(FakeModule(id = "low"))
        assertTrue(third.isEnabled("low"))
    }

    @Test fun revokedPermissionTurnsItOffAndFailedStartStaysOff() {
        val (registry, dir) = fixture()
        registry.register(FakeModule(id = "perm", androidPermissions = listOf("p"))); registry.setEnabled("perm", true)
        val revoked = reopen(dir) { false }; revoked.register(FakeModule(id = "perm", androidPermissions = listOf("p")))
        assertFalse(revoked.isEnabled("perm"))
    }

    @Test fun corruptConfigurationNeverTurnsAModuleBackOn() {
        val (_, dir) = fixture()
        java.io.File(dir, "states.json").writeText("{not json")
        val r = reopen(dir); r.register(FakeModule(id = "low")); r.enableByDefault("low")
        assertFalse("the owner's earlier choice is unknown, so nothing is switched on", r.isEnabled("low"))
        r.setEnabled("low", true); assertTrue("the owner can still switch it on himself", r.isEnabled("low"))
    }

    @Test fun stopAllIsNeverUndoneByDefaults() {
        val (registry, dir) = fixture()
        registry.register(FakeModule(id = "low")); registry.enableByDefault("low"); registry.stopAll()
        val again = reopen(dir); again.register(FakeModule(id = "low")); again.enableByDefault("low")
        assertFalse(again.isEnabled("low"))
    }

    @Test fun aToolIsANewObjectAfterDisableAndEnableSoOldCardsDie() {
        val (registry, _) = fixture()
        val module = FakeModule(); registry.register(module)
        registry.setEnabled(module.id, true, confirmed = true)
        val before = registry.enabledTools().single().tool
        registry.setEnabled(module.id, false); registry.setEnabled(module.id, true, confirmed = true)
        assertNotSame("X-02: a card waiting before the change must fail the identity check", before,
            registry.enabledTools().single().tool)
        assertEquals(registry.generationIfEnabled(module.id), registry.generationIfEnabled(module.id))
    }

    @Test fun theGenerationChangesOnEveryStopAndIsNullWhileOff() {
        val (registry, _) = fixture()
        val module = FakeModule(); registry.register(module)
        assertNull(registry.generationIfEnabled(module.id))
        registry.setEnabled(module.id, true, confirmed = true)
        val first = registry.generationIfEnabled(module.id)!!
        registry.setEnabled(module.id, false)
        assertNull(registry.generationIfEnabled(module.id))
        registry.setEnabled(module.id, true, confirmed = true)
        assertTrue(registry.generationIfEnabled(module.id)!! > first)
    }

    @Test fun aCorruptStateFileKeepsEverythingOffInsteadOfFallingBackToDefaults() {
        val (first, folder) = fixture()
        val a = FakeModule(); first.register(a); first.setEnabled(a.id, true, confirmed = true)
        first.setEnabled(a.id, false)                                   // the owner switched it off
        java.io.File(folder, "states.json").writeText("{ truncated")
        val again = ModuleRegistry(java.io.File(folder, "states.json"),
            ModuleAuditLog(java.io.File(folder, "audit.jsonl")))
        val b = FakeModule(); again.register(b); again.enableByDefault(b.id)
        assertFalse("X-07: no default may re-enable after state damage", again.isEnabled(b.id))
        assertTrue("the owner can still switch it on himself", again.setEnabled(b.id, true, confirmed = true))
    }

    @Test fun aFreshInstallStillGetsItsDefaults() {
        val (registry, _) = fixture()
        val module = FakeModule(); registry.register(module); registry.enableByDefault(module.id)
        assertTrue(registry.isEnabled(module.id))
    }

    @Test fun anOwnerOffChoiceSurvivesALostStateFileThroughTheAuditLog() {
        val (first, folder) = fixture()
        val a = FakeModule(); first.register(a); first.setEnabled(a.id, true, confirmed = true); first.setEnabled(a.id,
            false)
        java.io.File(folder, "states.json").delete()
        val again = ModuleRegistry(java.io.File(folder, "states.json"), ModuleAuditLog(java.io.File(folder,
            "audit.jsonl")))
        val b = FakeModule(); again.register(b); again.enableByDefault(b.id)
        assertFalse(again.isEnabled(b.id))
    }

    @Test fun aFailedDiskWriteStillStopsTheModuleAndIsDisclosed() {
        val (registry, folder) = fixture()
        val module = FakeModule(); registry.register(module); registry.setEnabled(module.id, true, confirmed = true)
        val file = java.io.File(folder, "states.json"); file.delete()
        file.mkdirs()   // a directory: the rename must fail
        java.io.File(file, "x").writeText("x")
        val result = registry.setEnabled(module.id, false)
        assertFalse("the disable reports that it was not stored", result)
        assertFalse(registry.isEnabled(module.id))
        assertEquals("cleanup ran although the write failed", 1, module.stops)
        assertFalse(registry.durable)
    }

    @Test fun aLostDecisionStaysLostAfterTheNextRestartToo() {
        val (_, dir) = fixture()
        java.io.File(dir, "states.json").writeText("{not json")
        val first = reopen(dir); first.register(FakeModule(id = "low"))
        val second = reopen(dir); second.register(FakeModule(id = "low")); second.enableByDefault("low")
        assertFalse("the lost decision is remembered, so nothing defaults on", second.isEnabled("low"))
        val third = reopen(dir); third.register(FakeModule(id = "low")); third.enableByDefault("low")
        assertFalse(third.isEnabled("low"))
    }

    @Test fun aDisableThatCouldNotBeSavedNeverComesBackAfterARestart() {
        val (registry, dir) = fixture()
        registry.register(FakeModule(id = "low")); assertTrue(registry.setEnabled("low", true))
        java.io.File(dir, "states.json.tmp").mkdirs()          // the next write cannot succeed
        registry.setEnabled("low", false)
        assertFalse(registry.durable); assertFalse(registry.isEnabled("low"))
        java.io.File(dir, "states.json.tmp").delete()
        val again = reopen(dir); again.register(FakeModule(id = "low")); again.enableByDefault("low")
        assertFalse("the older file said enabled, but the unsaved disable wins", again.isEnabled("low"))
    }

    @Test fun theOwnersStopEndsOldMcpWorkEvenIfItIsResumedAtOnce() {
        val (registry, _) = fixture()
        registry.register(FakeModule(id = "mcp")); registry.setEnabled("mcp", true)
        val before = registry.generationIfEnabled("mcp")
        val listener = registry.followOwnerStop()
        try {
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stopAll()
            org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = false)
        } finally { org.ecangi.agent.iaaa.screen.ScreenPolicy.removeStopListener(listener) }
        val after = registry.generationIfEnabled("mcp")
        assertNotEquals("an operation begun before the Stop can never continue", before, after)
    }

    @Test fun oneOwnerStopInvalidatesBothIndependentReadsAndMcpButModuleDisableIsLocal() {
        val (registry, _) = fixture()
        val gmail = FakeModule(id = "gmail-fixture")
        val radar = FakeModule(id = "radar-fixture")
        val mcp = FakeModule(id = "mcp")
        listOf(gmail, radar, mcp).forEach { registry.register(it); assertTrue(registry.setEnabled(it.id, true)) }
        val firstGmail = requireNotNull(registry.operationGeneration(gmail.id))
        val firstRadar = requireNotNull(registry.operationGeneration(radar.id))
        val firstMcp = registry.generationIfEnabled(mcp.id)
        registry.setEnabled(gmail.id, false)
        registry.setEnabled(gmail.id, true)
        assertNotEquals(firstGmail, registry.operationGeneration(gmail.id))
        assertEquals(firstRadar, registry.operationGeneration(radar.id))
        val freshGmail = requireNotNull(registry.operationGeneration(gmail.id))
        val listener = registry.followOwnerStop()
        try {
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stopAll()
            org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = false)
            assertFalse(registry.sameStopGeneration(firstRadar))
            assertFalse(registry.sameStopGeneration(freshGmail))
            assertNotEquals(firstMcp, registry.generationIfEnabled(mcp.id))
            assertTrue(registry.sameStopGeneration(requireNotNull(registry.operationGeneration(gmail.id))))
        } finally { org.ecangi.agent.iaaa.screen.ScreenPolicy.removeStopListener(listener) }
    }

    @Test fun ownerStopDoesNotWaitForRegistryDuringScreenDisable() {
        val dir = Files.createTempDirectory("stop-lock-order").toFile()
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val stopDone = java.util.concurrent.CountDownLatch(1)
        val disableDone = java.util.concurrent.CountDownLatch(1)
        val registry = ModuleRegistry(java.io.File(dir, "states.json"),
            ModuleAuditLog(java.io.File(dir, "audit.jsonl")), cancelTag = {
                entered.countDown()
                check(release.await(LOCK_TEST_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS))
            })
        registry.register(FakeModule(id = "mcp")); registry.setEnabled("mcp", true)
        val before = registry.generationIfEnabled("mcp")
        val screen = object : AgentModule by FakeModule(id = "screen") {
            override fun stop() {
                org.ecangi.agent.iaaa.screen.ScreenPolicy.stopAll()
                org.ecangi.agent.iaaa.screen.ScreenPolicy.resume()
            }
        }
        registry.register(screen); registry.setEnabled(screen.id, true)
        val listener = registry.followOwnerStop()
        val disable = Thread { registry.setEnabled(screen.id, false); disableDone.countDown() }.apply {
            isDaemon = true
        }
        val stop = Thread {
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stopAll(byOwner = true); stopDone.countDown()
        }.apply { isDaemon = true }
        try {
            disable.start()
            assertTrue(entered.await(LOCK_TEST_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS))
            stop.start()
            assertTrue("Stop must not wait for the registry monitor",
                stopDone.await(STOP_CALLBACK_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            release.countDown()
            org.ecangi.agent.iaaa.screen.ScreenPolicy.removeStopListener(listener)
        }
        assertTrue(disableDone.await(LOCK_TEST_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get())
        org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true)
        assertNotEquals(before, registry.generationIfEnabled("mcp"))
    }

    @Test fun aLostStateFileNeverUndoesStopAll() {
        for (trail in listOf(true, false)) {
            val (registry, dir) = fixture()
            registry.register(FakeModule(id = "low")); registry.enableByDefault("low")
            assertTrue(registry.stopAll())
            assertTrue(java.io.File(dir, "states.json").delete())
            if (!trail) assertTrue(java.io.File(dir, "audit.jsonl").delete())
            repeat(2) {
                val again = reopen(dir)
                again.register(FakeModule(id = "low")); again.enableByDefault("low")
                again.register(FakeModule(id = "new")); again.enableByDefault("new")
                assertFalse("trail=$trail", again.isEnabled("low") || again.isEnabled("new"))
            }
            val his = reopen(dir); his.register(FakeModule(id = "low"))
            assertTrue("he can switch it on himself", his.setEnabled("low", true))
            val later = reopen(dir); later.register(FakeModule(id = "low"))
            assertTrue(later.isEnabled("low"))
        }
    }

    @Test fun aStopAllInTheTrailAloneIsEnough() {
        val (registry, dir) = fixture()
        registry.register(FakeModule(id = "low")); registry.enableByDefault("low"); registry.stopAll()
        listOf("states.json", "states.json.off").forEach { assertTrue(java.io.File(dir, it).delete()) }
        val again = reopen(dir); again.register(FakeModule(id = "low")); again.enableByDefault("low")
        assertFalse(again.isEnabled("low"))
    }

    @Test fun aFullDiskAtTheStartNeitherThrowsNorLosesHisChoices() {
        val (registry, dir) = fixture()
        registry.register(FakeModule(id = "on")); registry.register(FakeModule(id = "off"))
        registry.setEnabled("on", true); registry.setEnabled("off", false)
        val blocked = java.io.File(dir, "states.json.tmp"); assertTrue(blocked.mkdirs())
        val trail = java.io.File(dir, "audit.jsonl"); trail.delete(); assertTrue(trail.mkdirs())
        val start = reopen(dir)
        start.register(FakeModule(id = "on")); start.register(FakeModule(id = "off")); start.enableByDefault("off")
        assertTrue(start.isEnabled("on")); assertFalse(start.isEnabled("off"))
        assertFalse("the failure is told", start.durable)
        blocked.delete(); trail.delete()
        val healthy = reopen(dir)
        healthy.register(FakeModule(id = "on")); healthy.register(FakeModule(id = "off"))
        assertTrue("a start that could not write is not a lost decision", healthy.isEnabled("on"))
        assertFalse(healthy.isEnabled("off")); assertTrue(healthy.durable)
    }

    @Test fun switchingOffADefaultThatCouldNotBeSavedSurvivesTheRestart() {
        val (registry, dir) = fixture()
        registry.register(FakeModule(id = "low")); registry.enableByDefault("low")
        val blocked = java.io.File(dir, "states.json.tmp"); assertTrue(blocked.mkdirs())
        assertFalse(registry.setEnabled("low", false))
        blocked.delete()
        val again = reopen(dir); again.register(FakeModule(id = "low")); again.enableByDefault("low")
        assertFalse("the file still said on, and that he had never decided", again.isEnabled("low"))
    }

    @Test fun onlyTheOwnersSwitchResumesWaitingWork() {
        val (registry, dir) = fixture()
        var resumed = 0
        class Waiting : AgentModule by FakeModule(id = "work") { override fun resumed() { resumed++ } }
        registry.register(Waiting()); registry.enableByDefault("work")
        assertEquals(0, resumed)
        registry.setEnabled("work", false); registry.setEnabled("work", true)
        assertEquals(1, resumed)
        reopen(dir).register(Waiting())
        assertEquals("not at every start", 1, resumed)
    }

    @Test fun aModuleWithoutItsCredentialsStaysOffUntilTheyAreThere() {
        val (registry, _) = fixture()
        var ready = false
        class Needs : AgentModule by FakeModule(id = "needs") { override val available get() = ready }
        registry.register(Needs()); registry.enableByDefault("needs"); registry.enableByDefault("unknown")
        assertFalse(registry.isEnabled("needs")); assertFalse(registry.setEnabled("unknown", true))
        ready = true
        registry.refreshDefaultAvailability("needs")
        assertTrue(registry.isEnabled("needs"))
        assertEquals("needs", registry.ownerOfTool("tool_needs")); assertNull(registry.ownerOfTool("none"))
        registry.recordToolAction("needs", success = false); registry.recordToolAction("needs", true, denied = true)
        assertEquals(listOf(ModuleAuditLog.Outcome.FAILED, ModuleAuditLog.Outcome.DENIED),
            registry.audit.read().takeLast(2).map { it.result })
    }

    @Test fun aModuleThatCannotStartIsNotShownAsOn() {
        val (registry, dir) = fixture()
        class Broken(val fails: Boolean) : AgentModule by FakeModule(id = "broken") {
            override fun start() = check(!fails)
        }
        registry.register(Broken(fails = true))
        assertFalse(registry.setEnabled("broken", true)); assertFalse(registry.isEnabled("broken"))
        val healthy = reopen(dir); healthy.register(Broken(fails = false))
        assertTrue(healthy.setEnabled("broken", true))
        val again = reopen(dir); again.register(Broken(fails = true))
        assertFalse(again.isEnabled("broken"))
    }

    /** The record says what really happened: an ending that failed is not written down as a success. */
    @Test fun theRecordTellsARegistrationAndHowASwitchOffEnded() {
        val folder = Files.createTempDirectory("module-registry").toFile()
        val log = java.io.File(folder, "audit.jsonl")
        val registry = ModuleRegistry(java.io.File(folder, "states.json"), ModuleAuditLog(log),
            cancelTag = { if (it.contains("bad")) error("cannot") }, permissionGranted = { true })
        listOf("good-one", "bad-one").forEach { registry.register(FakeModule(it)); registry.setEnabled(it, true) }
        assertTrue(registry.setEnabled("good-one", false)); assertFalse(registry.setEnabled("bad-one", false))
        val rows = log.readLines().map(::JSONObject)
        fun results(module: String, action: String) =
            rows.filter { it.getString("module") == module && it.getString("action") == action }.map {
                it.getString("result") }
        assertEquals(listOf("success"), results("good-one", "register"))
        assertEquals(listOf("success"), results("good-one", "disable"))
        assertEquals(listOf("failed"), results("bad-one", "disable"))
    }
}
