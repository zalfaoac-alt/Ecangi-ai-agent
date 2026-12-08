package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class D2ScheduleRetryClaimTest {
    @get:Rule val tmp = TemporaryFolder()
    private val due = LocalDateTime.parse("2026-12-08T07:16")
    private val token = "73fecaad-b870-4fca-a508-01333e8fe3d3"

    @Test fun overdueUnstartedRetryIsReplannedFromActualDiskButLegacyIsNotReplayed() {
        val file = File(tmp.root, "schedules.json")
        val e = pending(file)
        val recovered = requireNotNull(ScheduleStore(file).get(e.id, requireCurrent = true))
        assertEquals(due, ScheduledWorker.nextRun(recovered, due.minusSeconds(1)))
        val now = due.plusMinutes(20)
        assertEquals(now, ScheduledWorker.nextRun(recovered, now))
        assertEquals(LocalDateTime.parse("2026-12-15T07:00"), ScheduledWorker.nextRun(recovered.copy(retryToken = ""), now))
    }

    @Test fun twoWorkersAndAReopenedStoreCanClaimTheSameRetryOnlyOnce() {
        val file = File(tmp.root, "schedules.json")
        val e = pending(file)
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = List(2) {
                pool.submit<ScheduleStore.Entry?> {
                    check(gate.await(3, TimeUnit.SECONDS))
                    ScheduleStore(file).claimRetry(e.id, token, due.plusMinutes(20))
                }
            }
            gate.countDown()
            assertEquals(1, results.count { it.get(5, TimeUnit.SECONDS) != null })
        } finally { pool.shutdownNow() }
        val reopened = ScheduleStore(file)
        val mark = requireNotNull(reopened.get(e.id, requireCurrent = true))
        assertEquals("retry_outcome_unknown", mark.lastStatus)
        assertEquals("", mark.retryAt)
        assertNull(reopened.claimRetry(e.id, token, due.plusHours(1)))
        assertEquals(LocalDateTime.parse("2026-12-15T07:00"), ScheduledWorker.nextRun(mark, due.plusHours(1)))
    }

    @Test fun wrongTokenEarlyArrivalAndCancellationCannotConsumeThePendingRetry() {
        val file = File(tmp.root, "schedules.json")
        val e = pending(file)
        val s = ScheduleStore(file)
        assertNull(s.claimRetry(e.id, "wrong", due))
        assertNull(s.claimRetry(e.id, token, due.minusSeconds(1)))
        assertEquals(e, s.get(e.id, requireCurrent = true))
        s.update(e.id) { it.copy(enabled = false) }
        assertNull(ScheduleStore(file).claimRetry(e.id, token, due))
        assertNull(ScheduledWorker.nextRun(requireNotNull(s.get(e.id, requireCurrent = true)), due))
    }

    private fun pending(file: File): ScheduleStore.Entry {
        val s = ScheduleStore(file)
        val e = s.add(true, "07:00", "synthetic briefing", "2")
        return requireNotNull(s.update(e.id) { it.copy(lastStatus = "retrying", retryAt = due.toString(), retryToken = token) })
    }
}
