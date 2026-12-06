package org.ecangi.agent.cleanv2

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

internal enum class SpeechPlaybackResult {
    COMPLETE, PARTIAL, FAILED, INTERRUPTED, MUTED;

    val incompleteByError: Boolean get() = this == PARTIAL || this == FAILED
}

/** The engine retries once per segment before recording a loss; cancelled speech never uses this verdict. */
internal class SpeechSegmentProgress {
    enum class Step { RETRY, PLAYED, LOST }

    var index = 0
        private set
    private var failed = 0
    private var retried = false

    fun reset() {
        index = 0
        failed = 0
        retried = false
    }

    fun allowRetry() { retried = false }

    fun settle(error: Boolean): Step {
        if (error && !retried) {
            retried = true
            return Step.RETRY
        }
        retried = false
        index++
        if (error) failed++
        return if (error) Step.LOST else Step.PLAYED
    }

    fun completedResult(): SpeechPlaybackResult = when {
        index == 0 || failed == index -> SpeechPlaybackResult.FAILED
        failed > 0 -> SpeechPlaybackResult.PARTIAL
        else -> SpeechPlaybackResult.COMPLETE
    }
}

/**
 * Reads a whole answer aloud, however long: the text is cut at sentence ends into pieces the engine accepts
 * (SpeechText.chunks), each in its language's voice, played one after another in order. Each piece is watched:
 * an error is retried once and then skipped (counted, reported at the end), and a piece whose "done" never comes
 * is moved past after a generous time. Pause keeps the place; resume goes on from there; stop ends everything.
 */
class TtsManager(context: Context) : TextToSpeech.OnInitListener {
    companion object {
        /** Pure: the longest a piece may take before it is treated as stuck (speech ~15 characters/second, ×2 + 4 s). */
        fun deadline(text: String): Long = 4_000L + text.length * 1000L * 2 / 15
    }

    private val app = context.applicationContext
    private val output = VoiceOutputMute.forApp(app)
    val outputMuted = output.muted
    fun toggleOutputMuted() = output.setMuted(!outputMuted.value)

    private val main = Handler(Looper.getMainLooper())
    private val state = ReadAloudState()
    val playing = state.playing
    private var pieceId = ""
    private var completion: ((SpeechPlaybackResult) -> Unit)? = null
    private var started: (() -> Unit)? = null
    @Volatile private var isReady = false
    private val tts = TextToSpeech(app, this)
    private var queue: List<SpeechText.Part> = emptyList()
    private val progress = SpeechSegmentProgress()
    private var turn = ""
    var paused = false; private set
    private val watchdog = Runnable { pieceEnded(pieceId, failed = true) }
    private var closed = false
    private val unregisterOutput = output.registerStop(::stop)

    override fun onInit(status: Int) { main.post { if (!closed) initialize(status) } }

    private fun failedToStart() { initialised = true; isReady = false; if (state.activeId == turn && queue.isNotEmpty()) end(SpeechPlaybackResult.FAILED) }

    private fun initialize(status: Int) {
        if (status != TextToSpeech.SUCCESS) { failedToStart(); return }
        val listener = tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) { main.post {
                if (!closed && !outputMuted.value && !paused && state.activeId == turn && state.startedPlaying(utteranceId)) {
                    val callback = started; started = null; callback?.invoke()
                }
            } }
            override fun onDone(utteranceId: String) { main.post { pieceEnded(utteranceId, failed = false) } }
            @Deprecated("old engines") override fun onError(utteranceId: String) { main.post { pieceEnded(utteranceId, failed = true) } }
            override fun onError(utteranceId: String, errorCode: Int) { main.post { pieceEnded(utteranceId, failed = true) } }
            override fun onStop(utteranceId: String, interrupted: Boolean) { main.post {
                if (utteranceId == pieceId) state.clearPlayback()
            } }
        })
        if (listener == TextToSpeech.ERROR) { failedToStart(); return }
        val arabic = tts.setLanguage(Locale("ar"))
        val ok = arabic != TextToSpeech.LANG_MISSING_DATA && arabic != TextToSpeech.LANG_NOT_SUPPORTED
        val fallback = if (!ok) tts.setLanguage(Locale.getDefault()) else arabic
        isReady = fallback != TextToSpeech.LANG_MISSING_DATA && fallback != TextToSpeech.LANG_NOT_SUPPORTED
        initialised = true
        // The first answer arrived while the engine was still starting: read it now instead of losing it.
        if (state.activeId == turn && queue.isNotEmpty() && progress.index == 0) { if (isReady) play() else end(SpeechPlaybackResult.FAILED) }
    }
    @Volatile private var initialised = false

    /** [communication] = play on the call path, so the phone's echo canceller knows Eagle's voice (cut-in listening). */
    fun useCallPath(communication: Boolean) = runCatching {
        tts.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setUsage(if (communication) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT).build())
    }

    /** Compatibility for read-aloud surfaces: partial also means the answer was not fully read. */
    fun speak(text: String, onStart: () -> Unit = {}, onFinished: (Boolean) -> Unit = {}) =
        speakWithResult(text, onStart) { onFinished(it.incompleteByError) }

    internal fun speakWithResult(
        text: String, onStart: () -> Unit = {}, onFinished: (SpeechPlaybackResult) -> Unit
    ) {
        if (closed) { onFinished(SpeechPlaybackResult.FAILED); return }
        if (outputMuted.value) { onFinished(SpeechPlaybackResult.MUTED); return }
        state.clearPlayback(); main.removeCallbacks(watchdog); tts.stop()
        completion?.let { previous -> completion = null; previous(SpeechPlaybackResult.INTERRUPTED) }   // the earlier turn is told it ended
        turn = state.begin(); completion = onFinished; started = onStart
        val max = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000)
        queue = SpeechText.chunks(text, minOf(1_000, max - 1)).flatMap { SpeechText.parts(it) }.filter { it.text.isNotBlank() }
        progress.reset(); paused = false
        if (queue.isEmpty() || (initialised && !isReady)) { end(SpeechPlaybackResult.FAILED); return }
        if (initialised) play()   // otherwise initialize() starts it
    }

    private fun play() {
        if (outputMuted.value || closed) { stop(); return }
        if (paused || progress.index >= queue.size) {
            if (!paused) end(progress.completedResult())
            return
        }
        val p = queue[progress.index]
        voiceFor(p.lang)
        pieceId = state.queuedPiece(turn)
        main.removeCallbacks(watchdog); main.postDelayed(watchdog, deadline(p.text))
        if (tts.speak(p.text, TextToSpeech.QUEUE_FLUSH, null, pieceId) == TextToSpeech.ERROR) pieceEnded(pieceId, failed = true)
    }

    private fun pieceEnded(id: String, failed: Boolean) {
        if (id != pieceId || state.activeId != turn || paused || outputMuted.value || closed) return   // an old piece, a stopped turn, or paused
        main.removeCallbacks(watchdog)
        when (progress.settle(failed)) {
            SpeechSegmentProgress.Step.RETRY -> { play(); return }
            SpeechSegmentProgress.Step.LOST -> VoiceMetrics.add(app, VoiceMetrics.Kind.TTS_SEGMENT_FAILED)
            SpeechSegmentProgress.Step.PLAYED -> Unit
        }
        play()
    }

    private fun end(result: SpeechPlaybackResult) {
        main.removeCallbacks(watchdog)
        if (state.finish(turn)) {
            val c = completion; completion = null; started = null; queue = emptyList()
            c?.invoke(result)
        }
    }

    /** Pause keeps the place in the answer; resume continues from the piece that was playing. */
    fun pause() { if (state.activeId == turn && !paused) { paused = true; state.clearPlayback(); main.removeCallbacks(watchdog); tts.stop() } }
    fun resume() { if (paused && state.activeId == turn) { paused = false; progress.allowRetry(); play() } }

    fun stop() {
        main.removeCallbacks(watchdog); paused = false
        state.stop(); started = null; queue = emptyList()
        val callback = completion
        completion = null
        runCatching { tts.stop() }
        callback?.invoke(if (outputMuted.value) SpeechPlaybackResult.MUTED else SpeechPlaybackResult.INTERRUPTED)
    }

    /** A language the phone has no voice for falls back to the Arabic voice (never the previous piece's language). */
    private fun voiceFor(lang: String) {
        val locale = when (lang) { "en" -> Locale.US; "fr" -> Locale.FRANCE; else -> Locale("ar") }
        tts.setLanguage(if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) locale else Locale("ar"))
    }

    fun shutdown() {
        if (closed) return
        closed = true; isReady = false
        unregisterOutput(); stop(); tts.shutdown()
    }
}
