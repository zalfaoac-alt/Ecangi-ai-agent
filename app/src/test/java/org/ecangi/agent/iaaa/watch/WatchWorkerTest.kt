package org.ecangi.agent.iaaa.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchWorkerTest {
    private val a = Watch("a", "a", nextAt = 30)
    private val b = Watch("b", "b", nextAt = 20)
    private val off = Watch("c", "c", nextAt = 1, on = false)

    @Test fun thePhoneWakesForTheEarliestAndTheDueOnesGoInOrder() {
        assertEquals(20L, WatchWorker.next(listOf(a, b, off)))
        assertNull(WatchWorker.next(listOf(off)))
        assertEquals(listOf("b", "a"), WatchWorker.due(listOf(a, b, off), 30).map { it.id })
        assertTrue(WatchWorker.due(listOf(a), 29).isEmpty())
    }

    /**
     * D2-07: Android may wake Eagle hours late; his end holds all the same, and comes without waiting for the next
     * look.
     */
    @Test fun aLateWakeAfterHisEndEndsTheWatchInsteadOfLooking() {
        val ends = a.copy(nextAt = 30, until = 40)
        assertFalse(ends.finished(35))
        assertTrue("woken late", ends.finished(41))
        val slow = a.copy(nextAt = 900, until = 40)
        assertEquals(41L, WatchWorker.next(listOf(slow)))
        assertEquals(1, WatchWorker.due(listOf(slow), 41).size)
    }
}
