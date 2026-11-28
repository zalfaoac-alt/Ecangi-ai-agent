package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class RecordedVoiceRecognitionTest {
    @Test fun aRecognizedWordIsNeverAcceptedWhenTheEngineIgnoredTheClip() {
        assertNull(RecordedVoiceRecognition.Result("وقّف", false).acceptedText())
        assertNull(RecordedVoiceRecognition.Result("وقّف", true, 7).acceptedText())
        assertEquals("وقّف", RecordedVoiceRecognition.Result("  وقّف ", true).acceptedText())
    }

    @Test fun consumedSilenceIsNotAnInstruction() {
        assertNull(RecordedVoiceRecognition.Result(" ", true).acceptedText())
    }
}
