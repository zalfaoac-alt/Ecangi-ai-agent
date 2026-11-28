package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class CapturedAudioPipeTest {
    @Test fun ignoresReadinessAndRejectsBufferedFramesOrOpenWriter() {
        assertTrue(CapturedAudioPipe.consumed(true, false, true))
        assertFalse(CapturedAudioPipe.consumed(true, true, true))
        assertFalse(CapturedAudioPipe.consumed(true, false, false))
        assertFalse(CapturedAudioPipe.consumed(false, false, true))
    }
}
