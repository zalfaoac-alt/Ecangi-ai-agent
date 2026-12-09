package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

class D2DailyClockRollbackTest {
    @get:Rule val tmp = TemporaryFolder()
    private val sameDayBefore = LocalDateTime.parse("2026-12-08T06:50")
    private val sameDayDue = LocalDateTime.parse("2026-12-08T07:00")
    private val tomorrowDue = LocalDateTime.parse("2026-12-09T07:00")

    @Test fun replanCannotRescheduleTodaysCompletedOccurrenceAfterClockMovesBack() {
        val file = File(tmp.root, "schedules.json")
        val store = ScheduleStore(file)
        val e = store.add(true, "07:00", "synthetic local recurrence")
        val justCompleted = sameDayDue.plusMinutes(5)
        requireNotNull(store.update(e.id) {
            it.copy(lastRun = justCompleted.toString(), lastStatus = "ok", lastResult = "synthetic")
        })
        val reopened = requireNotNull(ScheduleStore(file).get(e.id, requireCurrent = true))
        assertEquals(tomorrowDue, ScheduledWorker.nextRun(reopened, sameDayBefore))
    }

    @Test fun newDailyOccurrenceStillPlansBeforeItsTime() {
        val file = File(tmp.root, "fresh.json")
        val e = ScheduleStore(file).add(true, "07:00", "synthetic local recurrence")
        val reopened = requireNotNull(ScheduleStore(file).get(e.id, requireCurrent = true))
        assertEquals(sameDayDue, ScheduledWorker.nextRun(reopened, sameDayBefore))
        assertEquals(tomorrowDue, ScheduledWorker.nextRun(reopened, sameDayDue.plusMinutes(5)))
    }
}
