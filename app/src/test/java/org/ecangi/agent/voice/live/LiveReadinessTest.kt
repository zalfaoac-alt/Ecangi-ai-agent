package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test
import org.ecangi.agent.voice.live.LiveReadiness.Phase

class LiveReadinessTest {
    @Test fun connectionAloneDoesNotMeanListening() {
        val s = LiveReadiness()
        assertEquals(Phase.STARTING, s.phase(1000, false))
        s.microphoneSent(1100)
        assertEquals(Phase.LISTENING, s.phase(1200, false))
        assertEquals(Phase.STREAM_UNCONFIRMED, s.phase(3700, false))
    }
    @Test fun busyThenWaitingThenPlaybackThenFreshAudio() {
        val s = LiveReadiness()
        s.microphoneSent(100)
        s.toolBusy(true)
        assertEquals(Phase.EXECUTING, s.phase(200, false))
        s.toolBusy(false)
        assertEquals(Phase.WAITING_RESPONSE, s.phase(300, false))
        assertEquals(Phase.SPEAKING, s.phase(400, true))
        s.turnComplete()
        assertEquals(Phase.SPEAKING, s.phase(4000, true))
        assertEquals(Phase.STREAM_UNCONFIRMED, s.phase(4100, false))
        s.microphoneSent(4200)
        assertEquals(Phase.LISTENING, s.phase(4201, false))
    }
    @Test fun AndroidSilencingCannotBeOverriddenByToolCompletion() {
        val s = LiveReadiness()
        s.microphoneSent(10)
        s.toolBusy(true)
        s.microphoneSilenced(true)
        s.toolBusy(false); s.turnComplete()
        assertEquals(Phase.MIC_UNAVAILABLE, s.phase(20, false))
        s.microphoneSilenced(false)
        assertEquals(Phase.STARTING, s.phase(21, false))
        s.microphoneSent(22)
        assertEquals(Phase.LISTENING, s.phase(23, false))
    }
}
