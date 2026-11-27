package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class RecognizerBeepTest {
    @Test fun musicAndTheOwnersOwnMuteAreLeftAlone() {
        assertTrue(RecognizerBeep.shouldQuiet(musicPlaying = false, alreadyMuted = false))
        assertFalse(RecognizerBeep.shouldQuiet(musicPlaying = true, alreadyMuted = false))
        assertFalse(RecognizerBeep.shouldQuiet(musicPlaying = false, alreadyMuted = true))
    }
}
