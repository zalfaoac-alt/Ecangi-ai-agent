package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ResearchChatDeliveryTest {
    @Test fun checkpointIsRetiredOnlyAfterTheTranscriptCanBeReopened() = runBlocking {
        var retired = 0
        assertFalse(ResearchChatDelivery.decide({ false }, { true }, { error("must not read") }) { retired++ })
        assertFalse(ResearchChatDelivery.decide({ true }, { true }, { false }) { retired++ })
        assertEquals(0, retired)
        assertTrue(ResearchChatDelivery.decide({ true }, { true }, { true }) { retired++ })
        assertEquals(1, retired)
    }

    @Test fun ordinaryChatsDoNotAttemptCheckpointCleanupOrReadback() = runBlocking {
        assertTrue(ResearchChatDelivery.decide({ false }, { false }, { error("no checkpoint") }) { error("no checkpoint") })
    }
}
