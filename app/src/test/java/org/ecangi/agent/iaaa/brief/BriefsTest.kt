package org.ecangi.agent.iaaa.brief

import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /**
     * Dot D6-08: the phone went off after the entry was written and before it was marked, or his list came from a
     * copy.
     */
    @Test fun anEntryThatIsAlreadyThereIsNotPutTwice() {
        val mine = ScheduleStore.Entry("7", true, "06:30", Briefs.day(), enabled = false)
        assertEquals("also one he moved or stopped", mine, Briefs.there(
            listOf(ScheduleStore.Entry("1", true, "08:00", "x"), mine), Briefs.day()))
        assertNull(Briefs.there(listOf(mine), Briefs.week()))
        assertNull("a reminder is not the brief", Briefs.there(listOf(mine.copy(daily = false)), Briefs.day()))
    }
}
