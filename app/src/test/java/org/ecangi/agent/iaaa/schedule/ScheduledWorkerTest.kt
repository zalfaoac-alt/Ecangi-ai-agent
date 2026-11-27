package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class ScheduledWorkerTest {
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
}
