package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.watch.Watch
import org.ecangi.agent.iaaa.watch.WatchState
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchScreenTest {
    @Test fun aWatchThatSeesNothingOrStandsStillSaysSo() {
        val w = Watch("a", "gold")
        assertTrue("Not looked at yet." in WatchWords.lines(w))
        val lines = WatchWords.lines(w.copy(known = WatchState("2600"), misses = 2, on = false, tellWhen =
            "below 2000")).joinToString("\n")
        listOf("Now: 2600", "I tell you when: below 2000", "last 2 looks", "Stopped").forEach {
            assertTrue(it, it in lines) }
    }
}
