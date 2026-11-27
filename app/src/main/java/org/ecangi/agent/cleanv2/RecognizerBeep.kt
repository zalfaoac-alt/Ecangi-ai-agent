package org.ecangi.agent.cleanv2

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Android plays a short "ding" every time listening starts again. While Eagle keeps listening, the media volume
 * (where that ding plays) is silenced for a moment around each restart — never while music or navigation is
 * playing, never if the owner muted it himself, and never the ringer or notifications. The muted state is kept
 * on the phone, so even if Eagle is closed in that moment the sound is restored the next time it starts.
 */
class RecognizerBeep(context: Context) {
    companion object {
        const val QUIET_MS = 700L
        /** Pure: silence the media stream now? */
        fun shouldQuiet(musicPlaying: Boolean, alreadyMuted: Boolean): Boolean = !musicPlaying && !alreadyMuted
    }

    private val audio = context.getSystemService(AudioManager::class.java)
    private val saved = context.applicationContext.getSharedPreferences("eagle_beep", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    init { if (saved.getBoolean("muted", false)) restore() }  // left muted by a closed Eagle: give the sound back

    fun quiet() {
        val a = audio ?: return
        val mine = saved.getBoolean("muted", false)
        if (!mine && shouldQuiet(a.isMusicActive, runCatching { a.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(true))) {
            if (runCatching { a.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0) }.isSuccess)
                saved.edit().putBoolean("muted", true).commit()
        }
        main.removeCallbacksAndMessages(this)
        main.postAtTime({ restore() }, this, android.os.SystemClock.uptimeMillis() + QUIET_MS)
    }

    fun restore() {
        if (!saved.getBoolean("muted", false)) return
        runCatching { audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
        saved.edit().putBoolean("muted", false).commit()
    }
}
