package org.ecangi.agent.cleanv2

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/** Only owns focus during response playback. Loss never restarts speech or recognition on its own. */
internal class VoiceFocus(context: Context) {
    interface Control {
        fun acquire(): Boolean
        fun release()
    }

    fun control(onLoss: () -> Unit): Control = object : Control {
        override fun acquire() = this@VoiceFocus.acquire(onLoss)
        override fun release() = this@VoiceFocus.release()
    }
    private val audio = context.getSystemService(AudioManager::class.java)
    private var active: AudioFocusRequest? = null

    private fun acquire(onLoss: () -> Unit): Boolean {
        release()
        if (audio == null) return false
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> if (change < 0 && active === request) onLoss() },
                Handler(Looper.getMainLooper()))
            .build()
        active = request
        if (audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return true
        active = null
        return false
    }

    private fun release() {
        val request = active ?: return
        active = null
        audio?.abandonAudioFocusRequest(request)
    }
}
