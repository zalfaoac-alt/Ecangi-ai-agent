package org.ecangi.agent.cleanv2.voice

import android.media.AudioDeviceInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkPhoneTest {
    @Test fun headphonesKeepEaglesVoiceOutOfTheMicrophone() {
        assertTrue(TalkPhone.onTheEars(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)))
        assertTrue(TalkPhone.onTheEars(listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)))
        assertFalse(TalkPhone.onTheEars(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)))
        assertFalse(TalkPhone.onTheEars(emptyList()))
    }

    @Test fun theSwitchIsOffUntilHeStartsIt() {
        assertFalse(TalkSwitch.on.value)
        TalkSwitch.start(); assertTrue(TalkSwitch.on.value)
        TalkSwitch.off(); assertFalse(TalkSwitch.on.value)
    }
}
