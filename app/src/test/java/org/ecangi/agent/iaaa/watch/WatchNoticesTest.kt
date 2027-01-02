package org.ecangi.agent.iaaa.watch

import org.ecangi.agent.iaaa.watch.Watch.Say
import org.ecangi.agent.iaaa.watch.Watch.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchNoticesTest {
    private val watch = Watch("w", "gold", known = WatchState("2600 USD"), misses = 3)

    @Test fun eachOccasionHasItsOwnPlainWords() {
        assertNull(WatchNotices.words(Step(watch, Say.NOTHING)))
        val said = Say.entries.filter { it != Say.NOTHING }.map {
            checkNotNull(WatchNotices.words(Step(watch, it, "It rose."))) }
        assertEquals(said.size, said.distinct().size)
        assertTrue(said.all { it.first == "gold" })
        assertEquals("It rose.", WatchNotices.words(Step(watch, Say.CHANGE, "It rose."))?.second)
        assertTrue("2600 USD" in WatchNotices.words(Step(watch, Say.CANNOT_SEE))!!.second)
        assertFalse("nothing was ever seen", "Last seen" in WatchNotices.words(Step(watch.copy(known = null),
            Say.CANNOT_SEE))!!.second)
    }
}
