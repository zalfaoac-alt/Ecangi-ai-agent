package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class TtsManagerTest {
    @Test fun aPieceIsTreatedAsStuckOnlyAfterAGenerousTime() {
        assertEquals(4_000L, TtsManager.deadline(""))
        assertTrue(TtsManager.deadline("x".repeat(1000)) > 1000 / 15 * 1000)    // never shorter than reading it
    }
}
