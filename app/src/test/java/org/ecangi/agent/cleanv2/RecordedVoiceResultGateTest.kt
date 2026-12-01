package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The gate that decides whether a recognition result may become a command. Deterministic: no engine involved. */
class RecordedVoiceResultGateTest {
    @Test fun textWithoutConsumedInputIsNeverAccepted() {
        assertNull(RecordedVoiceRecognition.Result("افتح الإعدادات", inputConsumed = false).acceptedText())
    }

    @Test fun textWithAnErrorIsNeverAccepted() {
        assertNull(RecordedVoiceRecognition.Result("افتح الإعدادات", inputConsumed = true, error = 7).acceptedText())
    }

    @Test fun blankTextIsNeverAccepted() {
        assertNull(RecordedVoiceRecognition.Result("   ", inputConsumed = true).acceptedText())
        assertNull(RecordedVoiceRecognition.Result(null, inputConsumed = true).acceptedText())
    }

    @Test fun consumedCleanTextIsAccepted() {
        assertEquals("افتح الإعدادات", RecordedVoiceRecognition.Result(" افتح الإعدادات ", inputConsumed = true).acceptedText())
    }
}
