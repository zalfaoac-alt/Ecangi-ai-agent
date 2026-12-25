package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModulePermit
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DailyWorkTest {
    private val dir = Files.createTempDirectory("daily-work").toFile()
    private val phone = FakePhone(dir).also { it.start() }

    /** The switch of the real module; the module itself plans alarms and is tested on the emulator. */
    private class Schedule : AgentModule {
        override val id = ScheduleModule.ID
        override val name = id
        override val description = id
        override val risk = ModuleRisk.LOW
        override val androidPermissions = emptyList<String>()
        override val tools = emptyList<NativeTool>()
        override val toolPermissions = emptyMap<String, ToolPermission>()
        override fun start() = Unit
        override fun stop() = Unit
    }

    @After fun end() = FakePhone.stop()

    @Test fun theOwnersSwitchAndHisStopRefuseADailyRun() {
        val registry = ModuleRegistry(File(dir, "states.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
        registry.register(Schedule())
        fun permit() = ModulePermit.take(registry, ScheduleModule.ID)
        assertEquals(DailyWork.SKIPPED_OFF, DailyWork.refusal(permit(), stopped = false))
        registry.setEnabled(ScheduleModule.ID, true)
        assertNull(DailyWork.refusal(permit(), stopped = false))
        assertEquals(DailyWork.SKIPPED_STOPPED, DailyWork.refusal(permit(), stopped = true))
        registry.stopAll()
        assertEquals("off says nothing, also after a Stop", DailyWork.SKIPPED_OFF,
            DailyWork.refusal(permit(), stopped = true))
    }

    @Test fun switchingOffCancelsQueuedRunsByTheTagTheyCarry() {
        val cancelled = mutableListOf<String>()
        val registry = ModuleRegistry(File(dir, "states.json"), ModuleAuditLog(File(dir, "audit.jsonl")),
            cancelTag = { cancelled += it })
        registry.register(Schedule())
        registry.setEnabled(ScheduleModule.ID, true); registry.setEnabled(ScheduleModule.ID, false)
        assertEquals(listOf(ScheduleModule.TAG), cancelled)
    }

    @Test fun aSkippedRunKeepsTheTaskAndItsLastResult() {
        val store = ScheduledWorker.store(phone)
        val task = store.add(true, "09:00", "synthetic brief")
        store.update(task.id) { it.copy(lastResult = "yesterday", retryAt = "2026-12-25T09:15") }
        val skipped = checkNotNull(DailyWork.skipped(store, task.id, "2026-12-25T09:00", DailyWork.SKIPPED_OFF))
        assertTrue(skipped.runnable)
        assertEquals(listOf("2026-12-25T09:00", DailyWork.SKIPPED_OFF, "", "yesterday"),
            listOf(skipped.lastRun, skipped.lastStatus, skipped.retryAt, skipped.lastResult))
    }

    /** Dot's case of 25 December 2026: off after the run began, before its first request. */
    @Test fun switchedOffAfterTheStartNothingIsAskedAnyMore() = kotlinx.coroutines.runBlocking {
        val registry = ModuleRegistry(File(dir, "states.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
        registry.register(Schedule()); registry.setEnabled(ScheduleModule.ID, true)
        val permit = ModulePermit.take(registry, ScheduleModule.ID)
        var asked = 0
        DailyWork.whileOn(permit) { asked++ }
        registry.setEnabled(ScheduleModule.ID, false)
        for (late in listOf(permit, null))
            assertTrue(runCatching { DailyWork.whileOn(late) { asked++ } }.exceptionOrNull()
                is kotlinx.coroutines.CancellationException)
        assertEquals(1, asked)
        registry.setEnabled(ScheduleModule.ID, true)
        assertTrue("nor when it is on again", runCatching { DailyWork.whileOn(permit) { asked++ } }.isFailure)
    }
}
