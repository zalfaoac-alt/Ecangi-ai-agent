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
}
