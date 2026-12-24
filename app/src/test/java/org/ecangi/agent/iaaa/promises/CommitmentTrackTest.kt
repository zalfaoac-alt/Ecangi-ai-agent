package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentTrackTest {
    @Test fun allTwelveStagesExistAndOnlyThreeAreFinished() {
        assertEquals(12, CommitmentStage.entries.size)
        assertEquals(setOf(CommitmentStage.FULFILLED, CommitmentStage.CANCELLED, CommitmentStage.DISMISSED),
            CommitmentStage.entries.filter { it.closed }.toSet())
    }

    @Test fun aNewTrackClaimsNothing() {
        val track = CommitmentTrack()
        assertEquals(CommitmentStage.PROPOSED, track.stage)
        assertEquals(CommitmentGrounding.AMBIGUOUS, track.grounding)
        assertTrue(track.history.isEmpty())
        assertFalse(track.detailed)
    }
}
