package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentWindowsTest {
    @Test fun theFirstSearchCoversThePastWithoutAGap() {
        val windows = CommitmentWindows.first(NOW, 30)
        assertEquals(NOW, windows.first().to)
        assertEquals(NOW - 30 * DAY, windows.last().from)
        windows.zipWithNext().forEach { (newer, older) -> assertEquals(newer.from, older.to) }
        assertEquals(5, windows.size)
    }

    @Test fun newTimeJoinsAWaitingStretchInsteadOfPilingUp() {
        var waiting = emptyList<MailWindow>()
        var reached = NOW
        repeat(20) {
            waiting = CommitmentWindows.extend(waiting, reached, reached + DAY / 24)
            reached += DAY / 24
        }
        assertEquals("twenty hours offline are one search", 1, waiting.size)
        assertTrue(waiting.single().from < NOW)
        assertEquals(reached, waiting.single().to)
        val old = MailWindow(NOW - 20 * DAY, NOW - 13 * DAY)
        assertEquals(2, CommitmentWindows.extend(listOf(old), NOW, NOW + 1000).size)
    }

    @Test fun aBusyStretchIsHalvedDownToAFewMinutes() {
        val (newer, older) = CommitmentWindows.split(MailWindow(NOW - DAY, NOW))
        assertEquals(NOW, newer.to)
        assertEquals(newer.from, older.to)
        assertEquals(NOW - DAY, older.from)
        assertTrue(CommitmentWindows.split(MailWindow(NOW - 60_000, NOW)).isEmpty())
        assertEquals(" after:100 before:201", CommitmentWindows.query(MailWindow(100_900, 200_100)))
    }
}
