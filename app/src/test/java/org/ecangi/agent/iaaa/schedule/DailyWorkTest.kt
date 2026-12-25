package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModulePermit
import org.ecangi.agent.iaaa.modules.ModuleRegistry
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

    @After fun end() = FakePhone.stop()

    @Test fun theOwnersSwitchAndHisStopRefuseADailyRun() {
        val registry = ModuleRegistry(File(dir, "states.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
        registry.register(ScheduleModule(phone))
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
        registry.register(ScheduleModule(phone))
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
}
