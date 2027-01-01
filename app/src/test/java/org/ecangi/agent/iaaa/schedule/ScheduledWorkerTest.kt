package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ScheduledWorkerTest {
    @Test fun entriesSurviveEncoding() {
        val e = ScheduleStore.Entry("a1", true, "07:00", "brief", lastResult = "sunny")
        assertEquals(e, ScheduleStore.decode(ScheduleStore.encode(e)))
    }

    @Test fun nextRunFollowsTheEntry() {
        val now = LocalDateTime.of(2026, 11, 27, 8, 0)
        assertEquals(LocalDateTime.of(2026, 11, 28, 7, 0),
            ScheduledWorker.nextRun(ScheduleStore.Entry("a", true, "07:00", "x"), now))
        assertEquals(LocalDateTime.of(2026, 12, 3, 9, 30),
            ScheduledWorker.nextRun(ScheduleStore.Entry("b", false, "2026-12-03T09:30", "x"), now))
        assertNull(ScheduledWorker.nextRun(ScheduleStore.Entry("c", true, "07:00", "x", enabled = false), now))
    }

    @Test fun aFailedRunIsRetriedOnceAndAlarmsNeverCollide() {
        val now = LocalDateTime.of(2026, 11, 27, 7, 1)
        val retrying = ScheduleStore.Entry("a2", true, "07:00", "x", lastStatus = "retrying",
            retryAt = "2026-11-27T07:16")
        assertEquals(LocalDateTime.of(2026, 11, 27, 7, 16), ScheduledWorker.nextRun(retrying, now))
        assertNotEquals(ScheduledWorker.requestCode("0000000a"), ScheduledWorker.requestCode("0000000b"))
        assertEquals(0x1f2e3d4c, ScheduledWorker.requestCode("1f2e3d4c"))
    }

    @Test fun missedOneTimeReminderNamesTheRecordedBlockReasonWithoutClaimingUserSawIt() {
        val e = ScheduleStore.Entry("a1", false, "2026-12-10T23:09", "اشرب الماء", enabled = false,
            lastRun = "2026-12-10T23:09", lastResult = "POST_NOTIFICATIONS_DENIED",
            missed = true, lastStatus = "not_shown")
        val line = ScheduledWorker.missedLine(e)
        assertTrue(line.contains("10/12/2026, 11:09 PM"))
        assertTrue(line.contains("POST_NOTIFICATIONS_DENIED"))
        assertTrue(ScheduledWorker.missedLine(e.copy(lastResult = "REMINDER_CHANNEL_DISABLED")).contains(
            "REMINDER_CHANNEL_DISABLED"))
    }

    @Test fun newDeliveryEvidenceRoundTripsAndLegacyRecordsStayUnknown() {
        val e = ScheduleStore.Entry("a1", false, "2026-12-10T23:09", "test")
        val legacy = ScheduleStore.encode(e)
        listOf("alarmRegistration", "alarmRegisteredAt", "registrationDetail", "alarmReceivedAt",
            "deliveryPath").forEach {
            legacy.remove(it)
        }
        val evidence = org.json.JSONObject(legacy.toString())
            .put("alarmRegistration", "exact").put("alarmRegisteredAt", "2026-12-10T21:07:25Z")
            .put("registrationDetail", "exact").put("alarmReceivedAt", "2026-12-10T21:09:00Z")
            .put("deliveryPath", "alarm")
        val reread = ScheduleStore.encode(ScheduleStore.decode(evidence))
        listOf("alarmRegistration", "alarmRegisteredAt", "registrationDetail", "alarmReceivedAt",
            "deliveryPath").forEach {
            assertEquals(it, evidence.getString(it), reread.getString(it))
            assertEquals(it, "", ScheduleStore.encode(ScheduleStore.decode(legacy)).optString(it))
        }
    }

    @Test fun onlyARunnableEntryHasAnAlarm() {
        val now = LocalDateTime.of(2026, 12, 25, 8, 0)
        val zone = java.time.ZoneId.of("Asia/Beirut")
        val daily = ScheduleStore.Entry("a", true, "09:00", "x")
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 0).atZone(zone).toInstant(),
            ScheduledWorker.alarmInstant(daily, now, zone))
        assertNull(ScheduledWorker.alarmInstant(daily.copy(enabled = false), now, zone))
        assertNull(ScheduledWorker.alarmInstant(daily.copy(daily = false, time = "unreadable"), now, zone))
        assertEquals("a retry in the past no longer counts", LocalDateTime.of(2026, 12, 25, 9, 0),
            ScheduledWorker.nextRun(daily.copy(retryAt = "2026-12-25T07:15"), now))
        assertTrue(ScheduledWorker.missedLine(daily.copy(lastResult = "")).endsWith("x"))
    }
}
