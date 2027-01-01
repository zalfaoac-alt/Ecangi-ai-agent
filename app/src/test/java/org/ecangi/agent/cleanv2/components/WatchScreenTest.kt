package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.watch.Watch
import org.ecangi.agent.iaaa.watch.WatchState
import org.junit.Assert.*
import org.junit.Test

class WatchScreenTest {
    @Test fun thePaceIsSaidAsAPersonWould() {
        assertEquals(listOf("Every 15 minutes", "Every hour", "Every 3 hours", "Every day", "Every 7 days"),
            listOf(15, 60, 180, 1440, 7 * 1440).map(WatchWords::pace))
    }

    @Test fun aWatchThatSeesNothingOrStandsStillSaysSo() {
        val w = Watch("a", "gold")
        assertTrue("Not looked at yet." in WatchWords.lines(w))
        val lines = WatchWords.lines(w.copy(known = WatchState("2600"), misses = 2, on = false, tellWhen = "below 2000")).joinToString("\n")
        listOf("Now: 2600", "I tell you when: below 2000", "last 2 looks", "Stopped").forEach { assertTrue(it, it in lines) }
    }

    @Test fun theNewestChangeStandsFirst() {
        val lines = WatchWords.history(Watch("a", "gold", history = listOf(WatchState("old", at = 1), WatchState("new", at = 2)))).lines()
        assertTrue(lines.first().endsWith("new") && lines.last().endsWith("old"))
    }
}
