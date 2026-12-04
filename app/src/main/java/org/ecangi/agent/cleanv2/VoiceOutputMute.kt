package org.ecangi.agent.cleanv2

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App playback only. Called on the main thread by the voice owners and explicit user control. */
internal class VoiceOutputMute(private val persisted: Preference) {
    interface Preference {
        fun readMuted(): Boolean
        fun writeMuted(muted: Boolean)
    }

    private val mutableMuted = MutableStateFlow(runCatching(persisted::readMuted).getOrDefault(true))
    val muted: StateFlow<Boolean> = mutableMuted.asStateFlow()
    private val stopPlayback = linkedSetOf<() -> Unit>()

    fun registerStop(stop: () -> Unit): () -> Unit {
        stopPlayback += stop
        return { stopPlayback -= stop }
    }

    fun setMuted(muted: Boolean) {
        if (mutableMuted.value == muted) return
        mutableMuted.value = muted
        // Stop every local speech output immediately, independent of preference I/O or another owner.
        if (muted) stopPlayback.toList().forEach { runCatching(it) }
        runCatching { persisted.writeMuted(muted) }
    }

    companion object {
        @Volatile private var instance: VoiceOutputMute? = null

        fun forApp(context: Context): VoiceOutputMute = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                VoiceOutputMute(object : Preference {
                    private fun preferences() = app.getSharedPreferences("eagle_voice_output", Context.MODE_PRIVATE)
                    override fun readMuted() = preferences().getBoolean("muted", false)
                    override fun writeMuted(muted: Boolean) {
                        // SharedPreferences retains its latest value through a normal app restart.
                        preferences().edit().putBoolean("muted", muted).apply()
                    }
                }).also { instance = it }
            }
        }
    }
}

/** Avoid a stale delayed echo listener reacquiring the microphone after speech ended or was muted. */
internal class SpeechEchoDelay(
    private val post: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit
) {
    constructor(handler: android.os.Handler) : this({ action, delay -> handler.postDelayed(action, delay) }, handler::removeCallbacks)

    private var pending: Runnable? = null

    fun afterStart(startEcho: () -> Unit) {
        cancel()
        val action = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                startEcho()
            }
        }
        pending = action
        post(action, 200)
    }

    fun cancel() {
        val previous = pending
        pending = null
        previous?.let(remove)
    }
}
