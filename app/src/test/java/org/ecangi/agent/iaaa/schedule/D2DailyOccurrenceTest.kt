package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class D2DailyOccurrenceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val due = LocalDateTime.parse("2026-12-08T07:00")
    private val file get() = File(tmp.root, "schedules.json")
    private val store get() = ScheduleStore(file)

    @Test fun completedSlotIsNotPlannedAgainAfterRollbackAndReopen() {
        val e = store.add(true, "07:00", "synthetic")
        assertNotNull(store.claimDaily(e.id, due, due.plusMinutes(5)))
        store.update(e.id) { it.copy(lastRun = due.plusMinutes(5).toString(), lastStatus = "ok") }
        val reopened = requireNotNull(store.get(e.id, requireCurrent = true))
        assertEquals(due.plusDays(1), ScheduledWorker.nextRun(reopened, due.minusMinutes(10)))
        assertNull(store.claimDaily(e.id, due, due.plusMinutes(10)))
    }

    @Test fun lateExecutionOfPreviousSlotDoesNotSuppressTheNextScheduledDate() {
        val e = store.add(true, "07:00", "synthetic")
        val nextMorning = due.plusDays(1).minusMinutes(10)
        assertNotNull(store.claimDaily(e.id, due, nextMorning))
        val reopened = requireNotNull(store.get(e.id, requireCurrent = true))
        assertEquals(due.plusDays(1), ScheduledWorker.nextRun(reopened, nextMorning))
        assertNotNull(store.claimDaily(e.id, due.plusDays(1), due.plusDays(1)))
        assertNull(store.claimDaily(e.id, due, due.plusDays(1)))
    }

    @Test fun concurrentDispatchCanClaimSameUnfinishedSlotOnlyOnce() {
        val e = store.add(true, "07:00", "synthetic")
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = List(8) { Callable { store.claimDaily(e.id, due, due) != null } }
            assertEquals(1, pool.invokeAll(jobs).count { it.get() })
            assertEquals("daily_outcome_unknown", store.get(e.id, requireCurrent = true)?.lastStatus)
            assertNull(store.claimDaily(e.id, due, due.plusMinutes(3)))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun doesNotClaimEarlyWrongSlotCancelledOrWhileRetryAuthorized() {
        val e = store.add(true, "07:00", "synthetic")
        assertNull(store.claimDaily(e.id, due, due.minusMinutes(1)))
        assertNull(store.claimDaily(e.id, due.minusMinutes(1), due))
        store.update(e.id) { it.copy(retryToken = "test") }
        assertNull(store.claimDaily(e.id, due, due))
        store.update(e.id) { it.copy(enabled = false, retryToken = "") }
        assertNull(store.claimDaily(e.id, due, due))
    }

    @Test fun ambiguousLegacySlotIsNotAutomaticallyDispatched() {
        val e = store.add(true, "07:00", "synthetic")
        store.update(e.id) { it.copy(lastRun = due.plusMinutes(5).toString(), lastStatus = "ok") }
        assertNull(store.claimDaily(e.id, due, due.plusMinutes(10)))
        assertNotNull(store.claimDaily(e.id, due.plusDays(1), due.plusDays(1)))
    }

    @Test fun legacyRetryCompletionTimestampIsNotAnOccurrenceIdentity() {
        val e = store.add(true, "07:00", "synthetic")
        val reopened = requireNotNull(store.update(e.id) {
            it.copy(lastRun = due.plusDays(1).minusMinutes(5).toString(), lastStatus = "ok")
        })
        assertEquals(due.plusDays(1), ScheduledWorker.nextRun(reopened, due.plusDays(1).minusMinutes(2)))
    }
}
