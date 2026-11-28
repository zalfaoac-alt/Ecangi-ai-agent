package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.VoiceReadinessCheck.Network
import org.ecangi.agent.cleanv2.VoiceReadinessReport.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceReadinessCheckTest {
    @Test fun offlinePassNeedsObservedDisconnectionAndProvenLocalComponents() {
        assertEquals(Status.PASS, VoiceReadinessCheck.offline(Network.DISCONNECTED, Network.DISCONNECTED, true).status)
        assertEquals(Status.INCONCLUSIVE, VoiceReadinessCheck.offline(Network.DISCONNECTED, Network.UNKNOWN, true).status)
        assertEquals(Status.INCONCLUSIVE, VoiceReadinessCheck.offline(Network.DISCONNECTED, Network.CONNECTED, true).status)
        assertEquals(Status.INCONCLUSIVE, VoiceReadinessCheck.offline(Network.DISCONNECTED, Network.DISCONNECTED, false).status)
    }
}
