package org.ecangi.agent.cleanv2

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build

/**
 * Root cause of Eagle hearing itself: its voice played on the media path, which the phone's echo canceller does not
 * know about. While Eagle speaks (and the owner wants to be able to cut in), its voice goes on the call path to the
 * loudspeaker, like the other side of a speaker-phone call: the phone then removes it from the microphone. Not used
 * during a real call, with headphones or Bluetooth (no loudspeaker echo there), or without an echo canceller.
 * Everything is put back as it was when Eagle stops speaking.
 */
object CallPath {
    /** Which voices are on the call path now (the chat and the floating mic each have one). */
    private val users = java.util.Collections.newSetFromMap(java.util.WeakHashMap<TtsManager, Boolean>())

    /** Pure: is the call path worth using for this output? */
    fun useful(cutInWanted: Boolean, echoCanceller: Boolean, inCall: Boolean, loudspeakerOnly: Boolean) =
        cutInWanted && echoCanceller && !inCall && loudspeakerOnly

    private fun loudspeakerOnly(am: AudioManager) = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none {
        it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    /** true = Eagle now speaks on the call path (the caller listens for cut-ins against its echo). */
    fun begin(context: Context, tts: TtsManager): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (tts in users) return true
        val inCall = am.mode != AudioManager.MODE_NORMAL && users.isEmpty()   // our own call-path mode is not a call
        if (!useful(VoiceSettings.cutIn(context), AcousticEchoCanceler.isAvailable(), inCall, loudspeakerOnly(am))) return false
        users += tts                                    // recorded before anything can fail, so end() always restores
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let(am::setCommunicationDevice)
        else @Suppress("DEPRECATION") { am.isSpeakerphoneOn = true }
        tts.useCallPath(true); true
    }.getOrDefault(false)

    fun end(context: Context, tts: TtsManager?) {
        if (tts == null || !users.remove(tts)) return
        runCatching { tts.useCallPath(false) }
        if (users.isNotEmpty()) return                  // the other voice is still speaking on it
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else @Suppress("DEPRECATION") { am.isSpeakerphoneOn = false }
            am.mode = AudioManager.MODE_NORMAL
        }
    }
}
