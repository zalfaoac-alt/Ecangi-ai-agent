package org.ecangi.agent.cleanv2.voice

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSoundTest {
    @Test fun aCallEndsTheReadingAndAShortNotificationDoesNot() = assertEquals(
        listOf(true, true, false, false),
        listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, AudioManager.AUDIOFOCUS_GAIN).map(VoiceSound::ends))
}
