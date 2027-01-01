package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTranscriberTest {
    @Test fun voiceNotesAreRecognised() {
        assertEquals("audio/ogg", AudioTranscriber.mimeOf("PTT-20261127-WA0003.opus"))
        assertEquals("audio/mp4", AudioTranscriber.mimeOf("memo.M4A"))
        assertTrue(AudioTranscriber.isAudio("a.mp3"))
        assertFalse(AudioTranscriber.isAudio("cv.pdf"))
    }
}
