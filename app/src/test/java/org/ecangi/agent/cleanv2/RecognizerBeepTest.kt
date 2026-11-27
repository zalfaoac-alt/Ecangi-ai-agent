package org.ecangi.agent.cleanv2

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test

class RecognizerBeepTest {
    @Test fun playingMusicAndTheOwnersOwnMuteAreLeftAlone() {
        val s = RecognizerBeep.streams(musicPlaying = true) { it == AudioManager.STREAM_SYSTEM }
        assertEquals(listOf(AudioManager.STREAM_NOTIFICATION), s)
        assertTrue(AudioManager.STREAM_MUSIC in RecognizerBeep.streams(false) { false })
    }
}
