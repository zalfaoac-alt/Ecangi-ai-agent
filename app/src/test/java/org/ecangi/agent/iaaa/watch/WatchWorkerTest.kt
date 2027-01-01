package org.ecangi.agent.iaaa.watch

import org.junit.Assert.*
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
}
