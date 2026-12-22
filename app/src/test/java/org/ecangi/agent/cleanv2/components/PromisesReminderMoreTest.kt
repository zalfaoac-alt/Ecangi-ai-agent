package org.ecangi.agent.cleanv2.components

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.schedule.ScheduleModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import javax.crypto.KeyGenerator

class PromisesReminderMoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val at = LocalDateTime.of(2026, 1, 5, 9, 30)
    private val utc = ZoneId.of("UTC")
    private val record = PromiseRecord("rec", PromiseKind.OWED_BY_OWNER, "Fixture", "fixture@example.test",
        "I will call back.", null, "thread1", "mail1", "I will call back.", 1L, PromiseStatus.OPEN)
    private val request = PromisesReminder.Request(record, at, at.minusHours(7), utc, 3L)

    private fun receipt(): JSONObject {
        val hash = MessageDigest.getInstance("SHA-256").digest(record.what.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return JSONObject()
            .put("receipt", "schedule-local-state-v1").put("operation", "remind_at").put("id", "recorded")
            .put("enabled", true).put("daily", false).put("days", "").put("time", request.deviceMinute.toString())
            .put("delivery_verified", false).put("instruction_hash", hash)
            .put("device_time", "2026-01-05T01:00Z[UTC]").put("alarm_registration", "exact")
            .put("pinned_instant", "2026-01-05T02:30:00Z")
    }

    private fun withRegistry(block: (ModuleRegistry) -> Unit) {
        val prior = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        DeviceKey.override = { key }
        try {
            ScreenPolicy.resume()
            val root = folder.newFolder()
            val registry = ModuleRegistry(File(root, "modules.json"), ModuleAuditLog(File(root, "audit.jsonl")))
            registry.register(object : AgentModule {
                override val id = ScheduleModule.ID
                override val name = "Schedules"
                override val description = "Synthetic reminder gate"
                override val risk = ModuleRisk.LOW
                override val androidPermissions = emptyList<String>()
                override val tools = emptyList<NativeTool>()
                override val toolPermissions = emptyMap<String, ToolPermission>()
                override fun start() = Unit
                override fun stop() = Unit
            })
            assertTrue(registry.setEnabled(ScheduleModule.ID, true, confirmed = true))
            block(registry)
        } finally {
            ScreenPolicy.stopped.set(false)
            DeviceKey.override = prior
        }
    }

    @Test fun aSavedReminderShowsTheBeirutTimeAsDetail() {
        val notice = PromisesReminder.outcome(request, receipt())
        assertEquals(R.string.promises_reminder_saved, notice.resource)
        assertEquals("Mon 05 Jan 2026, 9:30 AM (Asia/Beirut)", notice.detail)
    }

    @Test fun anInexactAlarmIsReportedAsLateWithTheSameDetail() {
        val notice = PromisesReminder.outcome(request, receipt().put("alarm_registration", "inexact"))
        assertEquals(R.string.promises_reminder_late, notice.resource)
        assertEquals("Mon 05 Jan 2026, 9:30 AM (Asia/Beirut)", notice.detail)
    }

    @Test fun anUnknownRegistrationStateIsNeverConfirmed() {
        val unknownRegistration = receipt().put("alarm_registration", "")
        assertEquals(R.string.promises_reminder_unconfirmed,
            PromisesReminder.outcome(request, unknownRegistration).resource)
    }

    @Test fun dispatchNeedsEveryConditionAtOnce() {
        val ready = PromisesReminder.DispatchState(3L, false, true, utc)
        assertTrue(PromisesReminder.mayDispatch(request, record, ready))
        assertFalse(PromisesReminder.mayDispatch(request, record, ready.copy(enabled = false, stopped = true)))
        assertFalse(PromisesReminder.mayDispatch(request, record.copy(status = PromiseStatus.DONE), ready))
        assertEquals(ready, PromisesReminder.DispatchState(3L, false, true, utc))
    }

    @Test fun aHealthyGuardedCommitChecksThenCommitsInOrder() = withRegistry { registry ->
        val lease = checkNotNull(registry.operationGeneration(ScheduleModule.ID))
        val steps = mutableListOf<String>()
        val value = PromisesReminder.guardedCommit(registry, lease, { steps += "check" }) {
            steps += "commit"
            42
        }
        assertEquals(42, value)
        assertEquals(listOf("check", "commit"), steps)
    }

    @Test fun aStoppedScreenRefusesTheCommitBeforeItsCheckpoint() = withRegistry { registry ->
        val lease = checkNotNull(registry.operationGeneration(ScheduleModule.ID))
        ScreenPolicy.stopped.set(true)
        val steps = mutableListOf<String>()
        val failure = runCatching {
            PromisesReminder.guardedCommit(registry, lease, { steps += "check" }) { steps += "commit" }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertTrue(steps.isEmpty())
    }

    @Test fun aFailingCheckpointStopsTheCommit() = withRegistry { registry ->
        val lease = checkNotNull(registry.operationGeneration(ScheduleModule.ID))
        var committed = false
        val failure = runCatching {
            PromisesReminder.guardedCommit(registry, lease, { throw CancellationException("scope changed") }) {
                committed = true
            }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertFalse(committed)
    }
}
