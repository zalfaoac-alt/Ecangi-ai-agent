package org.ecangi.agent.voice.live

import android.media.AudioDeviceInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAudioRouteTest {
    @Test fun onlyTheEarpieceIsReplacedByTheLoudspeaker() {
        assertTrue(LiveAudioRoute.needsSpeaker(null))
        assertTrue(LiveAudioRoute.needsSpeaker(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE))
        assertFalse(LiveAudioRoute.needsSpeaker(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertFalse(LiveAudioRoute.needsSpeaker(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertFalse(LiveAudioRoute.needsSpeaker(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
    }
}
