package org.ecangi.agent.cleanv2

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Android plays a short "ding" every time listening starts again. While Eagle keeps listening, that ding is
 * silenced for a moment around each restart. Only streams the owner had not muted himself are touched, music
 * that is playing is never cut, and everything comes back on its own after [QUIET_MS].
 */
class RecognizerBeep(context: Context) {
    companion object {
        const val QUIET_MS = 700L
        /** Pure: which streams to silence now. */
        fun streams(musicPlaying: Boolean, alreadyMuted: (Int) -> Boolean): List<Int> =
            listOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)
                .plus(if (musicPlaying) emptyList() else listOf(AudioManager.STREAM_MUSIC))
                .filterNot(alreadyMuted)
    }

    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val muted = mutableSetOf<Int>()

    fun quiet() {
        val a = audio ?: return
        val now = streams(a.isMusicActive) { s -> s in muted || runCatching { a.isStreamMute(s) }.getOrDefault(true) }
        now.forEach { s -> if (runCatching { a.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0) }.isSuccess) muted += s }
        main.removeCallbacksAndMessages(this)
        main.postAtTime({ restore() }, this, android.os.SystemClock.uptimeMillis() + QUIET_MS)
    }

    fun restore() {
        val a = audio ?: return
        muted.toList().forEach { s -> runCatching { a.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0) } }
        muted.clear()
    }
}
