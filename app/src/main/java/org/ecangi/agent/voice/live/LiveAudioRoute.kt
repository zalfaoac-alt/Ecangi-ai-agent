package org.ecangi.agent.voice.live

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * The echo canceller only works when the playback goes through the same call path as the microphone. The session
 * therefore runs in communication mode and, unless a headset or Bluetooth device is connected, speaks through the
 * loudspeaker (communication mode would otherwise send it to the earpiece).
 */
internal class LiveAudioRoute(private val audio: AudioManager) {
    private val previousMode = audio.mode
    private val previousSpeaker = if (Build.VERSION.SDK_INT < 31) audio.isSpeakerphoneOn else false

    fun start() {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) {
            val current = audio.communicationDevice?.type
            val speaker = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker != null && needsSpeaker(current)) audio.setCommunicationDevice(speaker)
        } else if (!audio.isWiredHeadsetOn && !audio.isBluetoothScoOn) audio.isSpeakerphoneOn = true
    }

    fun restore() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else audio.isSpeakerphoneOn = previousSpeaker
            audio.mode = previousMode
        }
    }

    companion object {
        /** Only the earpiece (or nothing chosen yet) is replaced by the loudspeaker; a headset or Bluetooth stays. */
        fun needsSpeaker(currentType: Int?): Boolean = currentType == null || currentType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
    }
}
