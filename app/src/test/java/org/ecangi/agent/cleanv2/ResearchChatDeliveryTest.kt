package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ResearchChatDeliveryTest {
    @Test fun checkpointIsRetiredOnlyAfterTheTranscriptCanBeReopened() = runBlocking {
        var retired = 0
        assertEquals(ResearchChatDelivery.Outcome.RESUME, ResearchChatDelivery.decide({ false }, { true }, { error("must not read") }) { retired++ })
        assertEquals(ResearchChatDelivery.Outcome.RESUME, ResearchChatDelivery.decide({ true }, { true }, { false }) { retired++ })
        assertEquals(0, retired)
        assertEquals(ResearchChatDelivery.Outcome.DELIVERED, ResearchChatDelivery.decide({ true }, { true }, { true }) { retired++ })
        assertEquals(1, retired)
    }

    @Test fun failureCannotBeTreatedAsDeliveredEvenWhenCheckpointCannotBeOpened() = runBlocking {
        assertEquals(ResearchChatDelivery.Outcome.NOT_SAVED, ResearchChatDelivery.decide(
            { throw java.io.IOException("synthetic write failure") }, { false }, { error("no checkpoint") }) { error("no checkpoint") })
        assertEquals(ResearchChatDelivery.Outcome.RESUME, ResearchChatDelivery.decide(
            { throw java.io.IOException("synthetic write failure") }, { true }, { true }) { error("must not retire") })
    }
}
