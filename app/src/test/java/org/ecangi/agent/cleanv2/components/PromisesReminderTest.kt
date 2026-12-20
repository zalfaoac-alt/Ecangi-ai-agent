package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.json.JSONObject
import org.junit.Assert.*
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
        assertTrue(PromisesReminder.mayDispatch(request, record, 7L, false, true, utc))
        assertFalse(PromisesReminder.mayDispatch(request, record, 7L, false, false, utc))
        assertFalse(PromisesReminder.mayDispatch(request, record, 7L, true, true, utc))
        assertFalse(PromisesReminder.mayDispatch(request, record, 8L, false, true, utc))
        assertFalse(PromisesReminder.mayDispatch(request, record, 7L, false, true, ZoneId.of("Europe/Paris")))
        assertFalse(PromisesReminder.mayDispatch(request, null, 7L, false, true, utc))
        assertFalse(PromisesReminder.mayDispatch(request, record.copy(what = "changed"), 7L, false, true, utc))
        assertFalse(PromisesReminder.mayDispatch(request, record.copy(status = PromiseStatus.DONE), 7L, false, true, utc))
    }

    private val expectedHash = MessageDigest.getInstance("SHA-256").digest(record.what.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun receipt(time: String = request.deviceMinute.toString(), zone: String = "UTC") = JSONObject()
        .put("receipt", "schedule-local-state-v1").put("operation", "remind_at").put("id", "recorded")
        .put("enabled", true).put("daily", false).put("days", "").put("time", time).put("delivery_verified", false)
        .put("instruction_hash", expectedHash).put("device_time", "2026-12-21T14:00Z[$zone]")
        .put("alarm_registration", "exact").put("pinned_instant", "2026-12-21T15:00:00Z")

    @Test fun readBackMustMatchRequestedMinuteAndZoneBeforeClaimingScheduled() {
        assertEquals(PromisesNotice(R.string.promises_reminder_saved, detail = "Mon 21 Dec 2026, 5:00 PM (Asia/Beirut)"),
            PromisesReminder.outcome(request, receipt()))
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
