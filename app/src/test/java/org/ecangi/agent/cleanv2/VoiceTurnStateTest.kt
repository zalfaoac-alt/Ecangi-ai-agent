package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.VoiceTurnState.Phase
import org.ecangi.agent.cleanv2.VoiceTurnState.State
import org.junit.Assert.*
import org.junit.Test

class VoiceTurnStateTest {
    @Test fun aTurnSubmitsAndSpeaksOnlyOnce() {
        val state = VoiceTurnState()
        val turn = state.start()!!
        assertNull(state.start())
        assertFalse(state.move(turn, Phase.THINKING))
        for (phase in listOf(Phase.LISTENING, Phase.USER_SPEAKING, Phase.ENDPOINTING, Phase.THINKING, Phase.BUFFERING, Phase.SPEAKING)) {
            assertTrue(state.move(turn, phase))
            assertFalse(state.move(turn, phase))
        }
        val next = state.next(turn)!!
        assertEquals(turn.session, next.session)
        assertEquals(2L, next.sequence)
        Phase.entries.forEach { assertFalse(state.move(turn, it)) }
    }

    @Test fun stopInvalidatesWorkBeforeCleanupAndDoesNotRestart() {
        val state = VoiceTurnState()
        val old = state.start()!!
        assertEquals(old, state.stop())
        assertNull(state.stop())
        assertNull(state.next(old))
        assertFalse(state.move(old, Phase.LISTENING))
        state.stopped(old)
        assertEquals(State.Idle, state.state.value)
        val newer = state.start()!!
        assertNotEquals(old.session, newer.session)
        state.stopped(old)
        assertEquals(newer, state.active?.turn)
    }

    @Test fun errorsAndMuteRequireExplicitRecovery() {
        for (phase in listOf(Phase.MUTED, Phase.ERROR)) {
            val state = VoiceTurnState()
            val turn = state.start()!!
            assertTrue(state.move(turn, phase))
            assertFalse(state.move(turn, Phase.LISTENING))
            assertNotNull(state.next(turn))
        }
    }
}
