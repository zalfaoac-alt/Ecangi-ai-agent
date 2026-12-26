package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/** The phone's sound: whose turn it is, a running call, and a closed volume. */
internal object VoiceSound {
    /** A short notification sound is not in the list: it does not end a reading. */
    private val LOST = setOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)

    /** Pure: does this change of turn end what Eagle is reading? */
    fun ends(change: Int) = change in LOST

    private fun manager(context: Context) = context.getSystemService(AudioManager::class.java)

    val SPEECH: AudioAttributes by lazy {
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }

    fun inCall(context: Context): Boolean =
        manager(context)?.mode.let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION }

    fun muted(context: Context): Boolean = manager(context)?.getStreamVolume(AudioManager.STREAM_MUSIC) == 0

    /** Other sound pauses until the returned call gives it back; null when the phone refuses, as during a call. */
    fun take(context: Context, kind: Int, onLost: () -> Unit): (() -> Unit)? {
        val manager = manager(context) ?: return null
        val request = AudioFocusRequest.Builder(kind).setAudioAttributes(SPEECH)
            .setOnAudioFocusChangeListener { change -> if (ends(change)) onLost() }.build()
        val granted = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return if (granted) { { manager.abandonAudioFocusRequest(request) } } else null
    }
}
