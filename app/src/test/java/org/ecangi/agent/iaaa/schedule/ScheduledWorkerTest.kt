package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledWorkerTest {
    @Test fun entriesSurviveEncoding() {
        val e = ScheduleStore.Entry("a1", true, "07:00", "brief", lastResult = "sunny")
        assertEquals(e, ScheduleStore.decode(ScheduleStore.encode(e)))
    }
}
