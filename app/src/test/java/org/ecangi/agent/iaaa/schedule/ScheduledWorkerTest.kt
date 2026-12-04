package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class ScheduledWorkerTest {
    @Test fun scheduledProviderRetryIsBoundedAndNeverRepeatsCredentialsOrQuotaFailures() {
        val kind = org.ecangi.agent.iaaa.ProviderErrors.Kind.TIMEOUT
        org.junit.Assert.assertTrue(ScheduledWorker.canRetryProvider(kind, "ok"))
        org.junit.Assert.assertFalse(ScheduledWorker.canRetryProvider(kind, "retrying"))
        for (blocked in listOf(org.ecangi.agent.iaaa.ProviderErrors.Kind.AUTHENTICATION,
                org.ecangi.agent.iaaa.ProviderErrors.Kind.BILLING, org.ecangi.agent.iaaa.ProviderErrors.Kind.RATE_LIMIT))
            org.junit.Assert.assertFalse(ScheduledWorker.canRetryProvider(blocked, "ok"))
    }

    @Test fun entriesSurviveEncoding() {
        val e = ScheduleStore.Entry("a1", true, "07:00", "brief", lastResult = "sunny")
        assertEquals(e, ScheduleStore.decode(ScheduleStore.encode(e)))
    }

    @Test fun nextRunFollowsTheEntry() {
        val now = LocalDateTime.of(2026, 11, 27, 8, 0)
        assertEquals(LocalDateTime.of(2026, 11, 28, 7, 0), ScheduledWorker.nextRun(ScheduleStore.Entry("a", true, "07:00", "x"), now))
        assertEquals(LocalDateTime.of(2026, 12, 3, 9, 30), ScheduledWorker.nextRun(ScheduleStore.Entry("b", false, "2026-12-03T09:30", "x"), now))
        assertNull(ScheduledWorker.nextRun(ScheduleStore.Entry("c", true, "07:00", "x", enabled = false), now))
    }

    @Test fun aFailedRunIsRetriedOnceAndAlarmsNeverCollide() {
        val now = LocalDateTime.of(2026, 11, 27, 7, 1)
        val retrying = ScheduleStore.Entry("a2", true, "07:00", "x", lastStatus = "retrying", retryAt = "2026-11-27T07:16")
        assertEquals(LocalDateTime.of(2026, 11, 27, 7, 16), ScheduledWorker.nextRun(retrying, now))
        assertNotEquals(ScheduledWorker.requestCode("0000000a"), ScheduledWorker.requestCode("0000000b"))
        assertEquals(0x1f2e3d4c, ScheduledWorker.requestCode("1f2e3d4c"))
    }
}
