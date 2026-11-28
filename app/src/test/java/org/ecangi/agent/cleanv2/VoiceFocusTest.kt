package org.ecangi.agent.cleanv2

import org.junit.Assert.assertFalse
import org.junit.Test

class VoiceFocusTest {
    @Test fun staleFocusLossCannotMoveStoppedSessionToError() {
        val state = VoiceTurnState()
        val turn = checkNotNull(state.start())
        state.stop()
        assertFalse(state.move(turn, VoiceTurnState.Phase.ERROR))
    }
}
