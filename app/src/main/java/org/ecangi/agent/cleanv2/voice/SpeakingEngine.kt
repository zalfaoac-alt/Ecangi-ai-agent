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
 * One engine at a time, opened at the first use. Answers and the time limit belong to the opening they were made for:
 * those of an engine already let go must never end the next one, or a reading would be lost without a sound.
 */
internal class OneEngine<T : Any>(
    private val later: (Long, () -> Unit) -> Unit, private val prepare: (T) -> Unit, private val shut: (T) -> Unit
) {
    var engine: T? = null
        private set
    private var ready = false
    private var opening = 0
    private var wish: ((T?) -> Unit)? = null

    /** [create] starts an engine and tells once if it works; [use] gets null when it does not. */
    fun with(create: (tell: (Boolean) -> Unit) -> T, use: (T?) -> Unit) {
        if (ready) { use(engine); return }
        wish = use
        if (engine != null) return
        val mine = ++opening
        // The answer waits its turn, because a phone may give it before the engine is even kept here.
        try {
            engine = create { ok -> later(0) { opened(mine, ok) } }
        } catch (_: RuntimeException) {
            opening++
            val waiting = wish
            wish = null
            waiting?.invoke(null)
            return
        }
        later(NO_ANSWER_MS) { opened(mine, false) }
    }

    private fun opened(which: Int, ok: Boolean) {
        val now = engine
        if (which != opening || ready || now == null) return
        ready = if (ok) try {
            prepare(now)
            true
        } catch (_: RuntimeException) { false } else false
        if (!ready) {
            engine = null  // clear state before releasing a failed instance
            opening++
            try { shut(now) } catch (_: RuntimeException) { /* not reusable */ }
        }
        val waiting = wish
        wish = null
        waiting?.invoke(engine)
    }

    /** The one who waits no longer wants it; the engine goes on opening for the next. */
    fun forgetWish() { wish = null }

    fun close() { wish = null; opening++; engine?.let(shut); engine = null; ready = false }

    companion object { const val NO_ANSWER_MS = 10_000L }
}

/**
 * The phone's one speaking engine. It is opened at the first use; until it is ready only the newest wish waits, so
 * quick taps never pile up and a cancelled one is never spoken (VOI-10).
 */
internal class SpeakingEngine(private val events: SpeechEvents) : Speaker {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val one = OneEngine<TextToSpeech>({ wait, work -> main.postDelayed(work, wait) }, {
        it.setAudioAttributes(VoiceSound.SPEECH)
        it.setOnUtteranceProgressListener(progress())
    }, { it.shutdown() })

    /** [use] gets null when the phone has no working engine. */
    fun with(context: Context, use: (TextToSpeech?) -> Unit) = one.with({ tell ->
        val opened = TextToSpeech.OnInitListener { status -> tell(status == TextToSpeech.SUCCESS) }
        TextToSpeech(context.applicationContext, opened, VoiceSources.speaker)
    }, use)

    /** Lets go of the engine, so the next use opens it again. */
    fun close() = one.close()

    fun rate(value: Float) { one.engine?.setSpeechRate(value) }

    override fun say(text: String, utterance: String, flush: Boolean): Boolean {
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        return one.engine?.speak(text, mode, null, utterance) == TextToSpeech.SUCCESS
    }

    override fun silence() { one.forgetWish(); one.engine?.stop() }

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
}
