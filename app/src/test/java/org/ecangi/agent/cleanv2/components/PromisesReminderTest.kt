package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.schedule.ScheduleModule
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId

class PromisesReminderTest {
    private val at = LocalDateTime.of(2026, 12, 21, 17, 0)
    private val utc = ZoneId.of("UTC")
    private val record = PromiseRecord("record", PromiseKind.OWED_BY_OWNER, "Fixture", "fixture@example.test",
        "I will send the draft.", null, "thread123", "mail123", "I will send the draft.", 1L, PromiseStatus.OPEN)
    private val request = PromisesReminder.Request(record, at, at.minusHours(2), utc, 7L)

    @Test fun staleClosedChangedDisabledAndStoppedRequestsAreRefused() {
        val ready = PromisesReminder.DispatchState(7L, false, true, utc)
        assertTrue(PromisesReminder.mayDispatch(request, record, ready))
        assertFalse(PromisesReminder.mayDispatch(request, record, ready.copy(enabled = false)))
        assertFalse(PromisesReminder.mayDispatch(request, record, ready.copy(stopped = true)))
        assertFalse(PromisesReminder.mayDispatch(request, record, ready.copy(generation = 8L)))
        assertFalse(PromisesReminder.mayDispatch(request, record, ready.copy(deviceZone = ZoneId.of("Europe/Paris"))))
        assertFalse(PromisesReminder.mayDispatch(request, null, ready))
        assertFalse(PromisesReminder.mayDispatch(request, record.copy(what = "changed"), ready))
        assertFalse(PromisesReminder.mayDispatch(request, record.copy(status = PromiseStatus.DONE), ready))
    }

    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    @Test fun rejectedBeforeCommitCanRetryButUnknownOutcomeCannotDuplicate() = withScheduleFixture { registry, store ->
        val lease = checkNotNull(registry.operationGeneration(ScheduleModule.ID))
        val denied = runCatching {
            PromisesReminder.commitReservation(store, request.copy(moduleGeneration = lease), registry, {
                throw kotlinx.coroutines.CancellationException("expired before write")
            }) { error("must not dispatch") }
        }
        assertTrue(denied.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(store.load().single().reminderHistory.isEmpty())
        assertTrue(runCatching {
            PromisesReminder.commitReservation(store, request.copy(moduleGeneration = lease), registry, {}) {
                error("outcome unknown")
            }
        }.isFailure)
        assertEquals("", store.load().single().reminderHistory[at.toString()])
        val current = request.copy(record = store.load().single())
        val refused = PromisesReminder.commitReservation(store, current.copy(moduleGeneration = lease), registry, {}) {
            error("must not duplicate")
        }
        assertEquals("REMINDER_ATTEMPT_EXISTS", refused.getJSONObject("error").getString("code"))
    }

    @Test fun revocationAfterUiAdmissionCannotReserveOrRegisterAndFreshLeaseCanRetry() =
        withScheduleFixture { registry, store ->
            val old = checkNotNull(registry.operationGeneration(ScheduleModule.ID))
            assertTrue(registry.setEnabled(ScheduleModule.ID, false))
            assertTrue(registry.setEnabled(ScheduleModule.ID, true, confirmed = true))
            assertTrue(runCatching {
                PromisesReminder.commitReservation(store, request.copy(moduleGeneration = old), registry, {}) {
                    error("stale dispatch")
                }
            }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertTrue(store.load().single().reminderHistory.isEmpty())
            val current = checkNotNull(registry.operationGeneration(ScheduleModule.ID))
            registry.invalidateForStop()
            assertTrue(runCatching {
                PromisesReminder.commitReservation(store, request.copy(moduleGeneration = current), registry, {}) {
                    error("stopped dispatch")
                }
            }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertTrue(store.load().single().reminderHistory.isEmpty())
            val fresh = checkNotNull(registry.operationGeneration(ScheduleModule.ID))
            val admitted = request.copy(moduleGeneration = fresh)
            val result = PromisesReminder.commitReservation(store, admitted, registry, {}) {
                JSONObject().put("registered", true)
            }
            assertTrue(result.getBoolean("registered"))
        }

    private fun withScheduleFixture(block: (ModuleRegistry, org.ecangi.agent.iaaa.promises.PromiseStore) -> Unit) {
        val prior = org.ecangi.agent.iaaa.deepmemory.DeviceKey.override
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { key }
        try {
            org.ecangi.agent.iaaa.screen.ScreenPolicy.resume()
            val root = folder.newFolder()
            val registry = ModuleRegistry(java.io.File(root, "modules.json"),
                org.ecangi.agent.iaaa.modules.ModuleAuditLog(java.io.File(root, "audit.jsonl")))
            registry.register(object : org.ecangi.agent.iaaa.modules.AgentModule {
                override val id = ScheduleModule.ID
                override val name = "Schedules"
                override val description = "Synthetic reminder gate"
                override val risk = org.ecangi.agent.iaaa.modules.ModuleRisk.LOW
                override val androidPermissions = emptyList<String>()
                override val tools = emptyList<org.ecangi.agent.iaaa.NativeTool>()
                override val toolPermissions = emptyMap<String, org.ecangi.agent.iaaa.ToolPermission>()
                override fun start() = Unit
                override fun stop() = Unit
            })
            assertTrue(registry.setEnabled(ScheduleModule.ID, true, confirmed = true))
            val store = org.ecangi.agent.iaaa.promises.PromiseStore(root)
            assertEquals(1, store.merge(listOf(record)))
            block(registry, store)
        } finally {
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = prior
        }
    }

    private val expectedHash = MessageDigest.getInstance("SHA-256").digest(record.what.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun receipt(time: String = request.deviceMinute.toString(), zone: String = "UTC") = JSONObject()
        .put("receipt", "schedule-local-state-v1").put("operation", "remind_at").put("id", "recorded")
        .put("enabled", true).put("daily", false).put("days", "").put("time", time).put("delivery_verified", false)
        .put("instruction_hash", expectedHash).put("device_time", "2026-12-21T14:00Z[$zone]")
        .put("alarm_registration", "exact").put("pinned_instant", "2026-12-21T15:00:00Z")

    @Test fun readBackMustMatchRequestedMinuteAndZoneBeforeClaimingScheduled() {
        val saved = PromisesNotice(R.string.promises_reminder_saved, detail = "Mon 21 Dec 2026, 5:00 PM (Asia/Beirut)")
        assertEquals(saved, PromisesReminder.outcome(request, receipt()))
        assertEquals(R.string.promises_reminder_unconfirmed,
            PromisesReminder.outcome(request, receipt(time = "2026-12-21T15:05")).resource)
        assertEquals(R.string.promises_reminder_unconfirmed,
            PromisesReminder.outcome(request, receipt(zone = "Etc/UTC")).resource)
        assertEquals(R.string.promises_reminder_unconfirmed,
            PromisesReminder.outcome(request, receipt().put("alarm_registration", "failed")).resource)
        val withoutPin = receipt().apply { remove("pinned_instant") }
        assertEquals(R.string.promises_reminder_unconfirmed, PromisesReminder.outcome(request, withoutPin).resource)
        assertEquals(R.string.promises_reminder_unconfirmed,
            PromisesReminder.outcome(request, receipt().put("pinned_instant", "2026-12-21T16:00:00Z")).resource)
        assertEquals(R.string.promises_reminder_unconfirmed,
            PromisesReminder.outcome(request, receipt().put("instruction_hash", "a".repeat(64))).resource)
    }

    @Test fun verifiedTimeIsNotProofOfExactRegistrationOrNotificationDelivery() {
        val inexact = receipt().put("alarm_registration", "inexact")
        assertEquals(R.string.promises_reminder_late, PromisesReminder.outcome(request, inexact).resource)
        val denied = receipt().put("notification_block_reason", "disabled_by_owner")
        assertEquals(R.string.promises_reminder_notifications, PromisesReminder.outcome(request, denied).resource)
    }
}
