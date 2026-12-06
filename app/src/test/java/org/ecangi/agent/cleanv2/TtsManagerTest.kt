package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class TtsManagerTest {
    @Test fun aPieceIsTreatedAsStuckOnlyAfterAGenerousTime() {
        assertEquals(4_000L, TtsManager.deadline(""))
        assertTrue(TtsManager.deadline("x".repeat(1000)) > 1000 / 15 * 1000)    // never shorter than reading it
    }

    @Test fun partialPlaybackIsReportedWhenOneSegmentFailsAndAnotherSucceeds() {
        val p = SpeechSegmentProgress()
        assertEquals(SpeechSegmentProgress.Step.RETRY, p.settle(true))
        assertEquals(0, p.index)
        assertEquals(SpeechSegmentProgress.Step.LOST, p.settle(true))
        assertEquals(SpeechSegmentProgress.Step.PLAYED, p.settle(false))
        assertEquals(SpeechPlaybackResult.PARTIAL, p.completedResult())
        assertTrue(p.completedResult().incompleteByError)
    }

    @Test fun recoveredRetryDoesNotCountAsLostAndTotalFailureIsDistinct() {
        val p = SpeechSegmentProgress()
        p.settle(true); p.settle(false)
        assertEquals(SpeechPlaybackResult.COMPLETE, p.completedResult())
        p.reset()
        p.settle(true); p.settle(true)
        assertEquals(SpeechPlaybackResult.FAILED, p.completedResult())
        assertFalse(SpeechPlaybackResult.INTERRUPTED.incompleteByError)
        assertFalse(SpeechPlaybackResult.MUTED.incompleteByError)
    }
}
