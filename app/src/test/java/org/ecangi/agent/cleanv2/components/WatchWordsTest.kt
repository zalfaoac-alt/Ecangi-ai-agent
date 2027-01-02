package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.watch.Watch
import org.ecangi.agent.iaaa.watch.WatchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchWordsTest {
    @Test fun thePaceIsSaidAsAPersonWould() {
        assertEquals(listOf("Every 15 minutes", "Every hour", "Every 3 hours", "Every day", "Every 7 days"),
            listOf(15, 60, 180, 1440, 7 * 1440).map(WatchWords::pace))
    }

    @Test fun theNewestChangeStandsFirst() {
        val lines = WatchWords.history(Watch("a", "gold", history = listOf(WatchState("old", at = 1),
            WatchState("new", at = 2)))).lines()
        assertTrue(lines.first().endsWith("new") && lines.last().endsWith("old"))
    }
}
