package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** What the engine tells about a piece of text, always on the main thread. */
internal interface SpeechEvents {
    fun started(utterance: String)
    fun range(utterance: String, start: Int, end: Int)
    /** [spoken] is false when the engine failed on it. */
    fun ended(utterance: String, spoken: Boolean)
}

/**
 * The phone's one speaking engine. It is opened at the first use; until it is ready only the newest wish waits, so
 * quick taps never pile up and a cancelled one is never spoken (VOI-10).
 */
internal class SpeakingEngine(private val events: SpeechEvents) : Speaker {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var engine: TextToSpeech? = null
    private var ready = false
    private var wish: ((TextToSpeech?) -> Unit)? = null

    /** [use] gets null when the phone has no working engine. */
    fun with(context: Context, use: (TextToSpeech?) -> Unit) {
        if (ready) { use(engine); return }
        wish = use
        if (engine != null) return
        val app = context.applicationContext
        val opened = TextToSpeech.OnInitListener { status -> main.post { opened(status == TextToSpeech.SUCCESS) } }
        engine = TextToSpeech(app, opened, VoiceSources.speaker)
        main.postDelayed({ if (!ready && engine != null) opened(false) }, NO_ANSWER_MS)
    }

    private fun opened(ok: Boolean) {
        if (ready || engine == null) return
        ready = ok
        if (ok) {
            engine?.setAudioAttributes(VoiceSound.SPEECH)
            engine?.setOnUtteranceProgressListener(progress())
        } else { engine?.shutdown(); engine = null }  // the next tap tries again
        val waiting = wish
        wish = null
        waiting?.invoke(engine)
    }

    /** Lets go of the engine, so the next use opens it again. */
    fun close() { wish = null; engine?.shutdown(); engine = null; ready = false }

    fun rate(value: Float) { engine?.setSpeechRate(value) }

    override fun say(text: String, utterance: String, flush: Boolean): Boolean {
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        return engine?.speak(text, mode, null, utterance) == TextToSpeech.SUCCESS
    }

    override fun silence() { wish = null; engine?.stop() }

    private fun progress() = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = tell(utteranceId) { events.started(it) }
        override fun onDone(utteranceId: String?) = tell(utteranceId) { events.ended(it, spoken = true) }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = tell(utteranceId) { events.ended(it, spoken = false) }
        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) =
            tell(utteranceId) { events.range(it, start, end) }
    }

    private fun tell(utterance: String?, what: (String) -> Unit) {
        if (utterance != null) main.post { what(utterance) }
    }

    private companion object { const val NO_ANSWER_MS = 10_000L }
}
