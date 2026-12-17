package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LiveVoiceServiceTest {
    @Test fun activityVisibilityIsNotPartOfSessionState() {
        val active = LiveSessionState(active = true, status = "listening", transcript = "text")
        assertTrue(active.copy(status = "app opened").active)
        val stopped = active.copy(active = false, transcript = "")
        assertFalse(stopped.active)
        assertTrue(stopped.transcript.isEmpty())
    }
}
