package org.ecangi.agent.cleanv2

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads a whole answer aloud, however long: the text is cut at sentence ends into pieces the engine accepts
 * (SpeechText.chunks), each in its language's voice, played one after another in order. Each piece is watched:
 * an error is retried once and then skipped (counted, reported at the end), and a piece whose "done" never comes
 * is moved past after a generous time. Pause keeps the place; resume goes on from there; stop ends everything.
 */
class TtsManager(context: Context) : TextToSpeech.OnInitListener {
    companion object {
        /** True while Eagle's voice is audible: the voice orb pulses with it (owner's test, Dec 11 2026). */
        val voicePlaying = kotlinx.coroutines.flow.MutableStateFlow(false)
        /** Pure: the longest a piece may take before it is treated as stuck (speech ~15 characters/second, ×2 + 4 s). */
        fun deadline(text: String): Long = 4_000L + text.length * 1000L * 2 / 15
    }

    private val app = context.applicationContext
    private val output = VoiceOutputMute.forApp(app)
    val outputMuted = output.muted
    fun toggleOutputMuted() = output.setMuted(!outputMuted.value)

    private val main = Handler(Looper.getMainLooper())
    private val state = ReadAloudState()
    private var completion: ((Boolean) -> Unit)? = null
    private var started: (() -> Unit)? = null
    @Volatile private var isReady = false
    private val tts = TextToSpeech(app, this)
    private var queue: List<SpeechText.Part> = emptyList()
    private var index = 0
    private var retried = false
    private var failures = 0
    private var turn = ""
    var paused = false; private set
    private val watchdog = Runnable { pieceEnded(current(), failed = true) }
    private var closed = false
    private var offlineOnly = false
    private val unregisterOutput = output.registerStop(::stop)

    override fun onInit(status: Int) { main.post { if (!closed) initialize(status) } }

    private fun failedToStart() { initialised = true; isReady = false; if (state.activeId == turn && queue.isNotEmpty()) end(failed = true) }

    private fun initialize(status: Int) {
        if (status != TextToSpeech.SUCCESS) { failedToStart(); return }
        val listener = tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) { main.post {
                if (!closed && !outputMuted.value && !paused && state.activeId == turn && utteranceId == current()) {
                    voicePlaying.value = true
                    val callback = started; started = null; callback?.invoke()
                }
            } }
            override fun onDone(utteranceId: String) { main.post { pieceEnded(utteranceId, failed = false) } }
            @Deprecated("old engines") override fun onError(utteranceId: String) { main.post { pieceEnded(utteranceId, failed = true) } }
            override fun onError(utteranceId: String, errorCode: Int) { main.post { pieceEnded(utteranceId, failed = true) } }
            override fun onStop(utteranceId: String, interrupted: Boolean) = Unit
        })
        if (listener == TextToSpeech.ERROR) { failedToStart(); return }
        val arabic = tts.setLanguage(Locale("ar"))
        val ok = arabic != TextToSpeech.LANG_MISSING_DATA && arabic != TextToSpeech.LANG_NOT_SUPPORTED
        val fallback = if (!ok) tts.setLanguage(Locale.getDefault()) else arabic
        isReady = fallback != TextToSpeech.LANG_MISSING_DATA && fallback != TextToSpeech.LANG_NOT_SUPPORTED
        initialised = true
        // The first answer arrived while the engine was still starting: read it now instead of losing it.
        if (state.activeId == turn && queue.isNotEmpty() && index == 0) { if (isReady) play() else end(failed = true) }
    }
    @Volatile private var initialised = false

    /** [communication] = play on the call path, so the phone's echo canceller knows Eagle's voice (cut-in listening). */
    fun useCallPath(communication: Boolean) = runCatching {
        tts.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setUsage(if (communication) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT).build())
    }

    /** [onStart] once, when the voice is first heard; [onFinished](failed) once, after the last piece (or stop). */
    fun speak(text: String, onStart: () -> Unit = {}, onFinished: (Boolean) -> Unit = {}) =
        speak(text, onStart, false, onFinished)

    internal fun speak(text: String, onStart: () -> Unit, offlineOnly: Boolean, onFinished: (Boolean) -> Unit) {
        if (closed) { onFinished(true); return }
        if (outputMuted.value) { onFinished(false); return }  // intentionally silent, not an engine error
        main.removeCallbacks(watchdog); tts.stop()
        completion?.let { previous -> completion = null; previous(false) }   // the earlier turn is told it ended
        this.offlineOnly = offlineOnly
        turn = state.begin(); completion = onFinished; started = onStart
        val max = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000)
        queue = SpeechText.chunks(text, minOf(1_000, max - 1)).flatMap { SpeechText.parts(it) }.filter { it.text.isNotBlank() }
        index = 0; retried = false; failures = 0; paused = false
        if (queue.isEmpty() || (initialised && !isReady)) { end(failed = true); return }
        if (initialised) play()   // otherwise initialize() starts it
    }

    private fun current() = "$turn#$index"

    private fun play() {
        if (outputMuted.value || closed) { stop(); return }
        if (paused || index >= queue.size) { if (!paused) end(failures > 0 && failures == queue.size); return }
        val p = queue[index]
        if (!voiceFor(p.lang)) { pieceEnded(current(), failed = true); return }
        tts.setSpeechRate(VoiceSpeed.rate(app))
        main.removeCallbacks(watchdog); main.postDelayed(watchdog, deadline(p.text) * 13 / 10)
        if (tts.speak(p.text, TextToSpeech.QUEUE_FLUSH, null, current()) == TextToSpeech.ERROR) pieceEnded(current(), failed = true)
    }

    private fun pieceEnded(id: String, failed: Boolean) {
        if (id != current() || state.activeId != turn || paused || outputMuted.value || closed) return   // an old piece, a stopped turn, or paused
        main.removeCallbacks(watchdog)
        if (failed && !retried) { retried = true; play(); return }          // one more try for this piece
        if (failed) { failures++; VoiceMetrics.add(app, VoiceMetrics.Kind.TTS_SEGMENT_FAILED) }
        retried = false; index++; play()
    }

    private fun end(failed: Boolean) {
        main.removeCallbacks(watchdog); voicePlaying.value = false
        if (state.finish(turn)) {
            val c = completion; completion = null; started = null; queue = emptyList()
            c?.invoke(failed)
        }
    }

    /** Pause keeps the place in the answer; resume continues from the piece that was playing. */
    fun pause() { if (state.activeId == turn && !paused) { paused = true; voicePlaying.value = false; main.removeCallbacks(watchdog); tts.stop() } }
    fun resume() { if (paused && state.activeId == turn) { paused = false; retried = false; play() } }

    fun stop() {
        main.removeCallbacks(watchdog); paused = false; voicePlaying.value = false
        state.stop(); started = null; queue = emptyList()
        val callback = completion
        completion = null
        runCatching { tts.stop() }
        callback?.invoke(false)
    }

    /** A language the phone has no voice for falls back to the Arabic voice (never the previous piece's language). */
    private fun voiceFor(lang: String): Boolean {
        val locale = when (lang) { "en" -> Locale.US; "fr" -> Locale.FRANCE; else -> Locale("ar") }
        if (offlineOnly) {
            val voice = tts.voices?.filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language && "notInstalled" !in it.features.orEmpty() }
                ?.sortedBy { it.name }?.firstOrNull() ?: return false
            return tts.setVoice(voice) == TextToSpeech.SUCCESS
        }
        tts.setLanguage(if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) locale else Locale("ar"))
        return true
    }

    fun shutdown() {
        if (closed) return
        closed = true; isReady = false
        unregisterOutput(); stop(); tts.shutdown()
    }
}
