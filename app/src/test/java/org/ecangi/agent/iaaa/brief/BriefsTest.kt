package org.ecangi.agent.iaaa.brief

import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.*
import org.junit.Test

class BriefsTest {
    @Test fun eachIsPutInHisListOnceOnly() {
        assertEquals(setOf("brief_day", "brief_week"), Briefs.missing(emptySet()).keys)
        assertEquals(setOf("brief_week"), Briefs.missing(setOf("brief_day")).keys)
        assertEquals(emptySet<String>(), Briefs.missing(setOf("brief_day", "brief_week")).keys)
        Briefs.missing(emptySet()).values.forEach { (time, days, words) ->
            assertNotNull(ScheduleStore.timeOfDay(time))
            assertTrue(words.isNotBlank())
            assertTrue(days.isEmpty() || ScheduleStore.daySet(days) == setOf(7))
        }
    }

    @Test fun theShortNoteIsSilentOnlyWhileTheBriefReallyComes() {
        val entry = ScheduleStore.Entry("1", true, "08:00", "x", lastStatus = "ok")
        assertTrue(Briefs.speaks(entry))
        assertFalse(Briefs.speaks(null))
        assertFalse(Briefs.speaks(entry.copy(enabled = false)))
        assertFalse(Briefs.speaks(entry.copy(lastStatus = "failed")))
        assertFalse(Briefs.speaks(entry.copy(lastStatus = "skipped_module_off")))
    }
}
