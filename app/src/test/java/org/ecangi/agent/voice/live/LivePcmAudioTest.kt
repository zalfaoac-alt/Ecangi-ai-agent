package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LivePcmAudioTest {
    @Test fun playbackFenceDoesNotReleaseMicrophoneJustBecauseTheQueueWasRead() {
        val q = LivePlaybackQueue()
        q.offer(ByteArray(4800))
        val frame = q.poll()!!
        assertTrue(q.muted)
        q.drained(frame.generation)
        assertFalse(q.muted)
    }
}
