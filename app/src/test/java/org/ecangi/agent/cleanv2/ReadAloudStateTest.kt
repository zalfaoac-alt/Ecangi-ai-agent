package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class ReadAloudStateTest {
    @Test fun staleCallbackCannotFinishNewUtterance() {
        val state = ReadAloudState()
        val first = state.begin()
        val second = state.begin()
        assertNotEquals(first, second)
        assertFalse(state.finish(first))
        assertEquals(second, state.activeId)
        assertTrue(state.finish(second))
        assertNull(state.activeId)
        assertFalse(state.finish(second))
    }
    @Test fun stopInvalidatesPendingCallbacks() {
        val state = ReadAloudState()
        val id = state.begin()
        state.stop()
        assertFalse(state.finish(id))
        assertNull(state.activeId)
    }
    @Test fun queueingIsNotPlayingAndOnlyCurrentEngineStartLightsTheCue() {
        val state = ReadAloudState()
        val turn = state.begin()
        val first = state.queuedPiece(turn)
        assertFalse(state.playing.value)
        assertFalse(state.startedPlaying("another engine callback"))
        assertTrue(state.startedPlaying(first))
        assertTrue(state.playing.value)
        val next = state.queuedPiece(turn)
        assertFalse(state.playing.value)
        assertFalse(state.startedPlaying(first))
        assertTrue(state.startedPlaying(next))
        assertTrue(state.finish(turn))
        assertFalse(state.playing.value)
    }

    @Test fun stopClearsPlaybackAndRejectsLateEngineStartEvenAfterUnmuting() {
        val state = ReadAloudState()
        val first = state.queuedPiece(state.begin())
        assertTrue(state.startedPlaying(first))
        state.stop()
        assertFalse(state.playing.value)
        assertFalse(state.startedPlaying(first))
        val resumed = state.queuedPiece(state.begin())
        assertNotEquals(first, resumed)
        assertFalse(state.startedPlaying(first))
        assertFalse(state.playing.value)
        assertTrue(state.startedPlaying(resumed))
    }

    @Test fun interruptionAndRetryDoNotAcceptTheOldCallback() {
        val state = ReadAloudState()
        val turn = state.begin()
        val original = state.queuedPiece(turn)
        assertTrue(state.startedPlaying(original))
        state.clearPlayback()
        assertFalse(state.playing.value)
        assertFalse(state.startedPlaying(original))
        val retry = state.queuedPiece(turn)
        assertNotEquals(original, retry)
        assertFalse(state.startedPlaying(original))
        assertTrue(state.startedPlaying(retry))
    }
}
