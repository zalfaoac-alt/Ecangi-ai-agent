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
        /** Pure: the longest a piece may take before it is treated as stuck (speech ~15 characters/second, ×2 + 4 s). */
        fun deadline(text: String): Long = 4_000L + text.length * 1000L * 2 / 15

        internal fun localVoices(voices: Set<android.speech.tts.Voice>?) = voices.orEmpty()
            .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .sortedByDescending { it.quality }

        internal fun voiceTag(preferred: String, installed: List<String>): String? {
            val base = Locale.forLanguageTag(preferred).language
            return installed.firstOrNull { it.equals(preferred, true) }
                ?: installed.firstOrNull { Locale.forLanguageTag(it).language == base }
        }
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val state = ReadAloudState()
    private var completion: ((Boolean) -> Unit)? = null
    private var started: (() -> Unit)? = null
    @Volatile private var isReady = false
    private val tts = TextToSpeech(app, this)
    private var queue: List<SpeechText.Part> = emptyList()
    private var index = 0
    private var audiblePiece: String? = null
    private var retried = false
    private var failures = 0
    private var turn = ""
    private var attempt = 0L
    private var language: VoiceSettings.Language? = null
    private var closed = false
    var localeTag: String? = null
        private set
    var paused = false; private set
    private var watchdog: Runnable? = null

    override fun onInit(status: Int) { main.post { try { initialize(status) } catch (e: RuntimeException) { failedToStart() } } }

    private fun failedToStart() { initialised = true; isReady = false; if (state.activeId == turn && queue.isNotEmpty()) end(failed = true) }

    private fun initialize(status: Int) {
        if (closed) return
        if (status != TextToSpeech.SUCCESS) { failedToStart(); return }
        val listener = tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) { main.post { if (utteranceId == current() && state.activeId == turn && !paused) { audiblePiece = utteranceId; started?.invoke(); started = null } } }
            override fun onDone(utteranceId: String) { main.post { pieceEnded(utteranceId, failed = false) } }
            @Deprecated("old engines") override fun onError(utteranceId: String) { main.post { pieceEnded(utteranceId, failed = true) } }
            override fun onError(utteranceId: String, errorCode: Int) { main.post { pieceEnded(utteranceId, failed = true) } }
            override fun onStop(utteranceId: String, interrupted: Boolean) = Unit
        })
        if (listener == TextToSpeech.ERROR) { failedToStart(); return }
        isReady = true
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
    fun speak(text: String, onStart: () -> Unit = {}, language: VoiceSettings.Language? = null,
              onFinished: (Boolean) -> Unit = {}) {
        if (closed) { onFinished(true); return }
        stop()
        this.language = language
        turn = state.begin(); completion = onFinished; started = onStart
        val max = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000)
        queue = SpeechText.chunks(text, minOf(1_000, max - 1)).flatMap { SpeechText.parts(it, when (language) { VoiceSettings.Language.ENGLISH -> "en"; VoiceSettings.Language.FRENCH -> "fr"; else -> null }) }.filter { it.text.isNotBlank() }
        index = 0; retried = false; failures = 0; paused = false; localeTag = null
        if (queue.isEmpty() || (initialised && !isReady)) { end(failed = true); return }
        if (initialised) play()   // otherwise initialize() starts it
    }

    private fun current() = "$turn#$index#$attempt"

    private fun play() {
        if (paused || index >= queue.size) { if (!paused) end(failures > 0); return }
        val p = queue[index]
        val id = "$turn#$index#${++attempt}"
        clearWatchdog()
        watchdog = Runnable { pieceEnded(id, failed = true) }.also { main.postDelayed(it, deadline(p.text)) }
        if (!voiceFor(p.lang) || runCatching { tts.speak(if (retried) p.text else VoicePronunciation.apply(p.text), TextToSpeech.QUEUE_FLUSH, null, id) }.getOrDefault(TextToSpeech.ERROR) == TextToSpeech.ERROR) {
            main.post { pieceEnded(id, failed = true) }
        }
    }

    private fun pieceEnded(id: String, failed: Boolean) {
        if (id != current() || state.activeId != turn || paused) return   // an old piece, a stopped turn, or paused
        clearWatchdog()
        if (failed && !retried && audiblePiece != id) {
            VoiceDiagnostics.report(app, VoiceDiagnostics.Event.TTS_RETRY)
            retried = true; play(); return
        }
        if (failed) {
            failures++
            VoiceMetrics.add(app, VoiceMetrics.Kind.TTS_SEGMENT_FAILED)
            if (language != null) { runCatching { tts.stop() }; end(failed = true); return }
        }
        retried = false; index++; play()
    }

    private fun end(failed: Boolean) {
        clearWatchdog()
        if (state.finish(turn)) { val c = completion; completion = null; started = null; c?.invoke(failed) }
    }

    /** Pause keeps the place in the answer; resume continues from the piece that was playing. */
    fun pause() { if (state.activeId == turn && !paused) { paused = true; clearWatchdog(); runCatching { tts.stop() } } }
    fun resume() { if (paused && state.activeId == turn) { paused = false; retried = false; play() } }

    fun stop() {
        clearWatchdog(); paused = false
        state.stop(); started = null; audiblePiece = null
        val callback = completion
        completion = null
        runCatching { tts.stop() }
        callback?.invoke(false)
    }

    private fun clearWatchdog() {
        watchdog?.let(main::removeCallbacks)
        watchdog = null
    }

    /** Never select a network voice as a side effect of setting the language. */
    private fun voiceFor(lang: String): Boolean = runCatching {
        val preferred = when (lang) {
            "en" -> "en-US"
            "fr" -> "fr-FR"
            else -> if (language == VoiceSettings.Language.ARABIC) "ar" else "ar-LB"
        }
        val installed = localVoices(tts.voices)
        val tag = voiceTag(preferred, installed.map { it.locale.toLanguageTag() }) ?: return false
        val chosen = installed.first { it.locale.toLanguageTag() == tag }
        if (tts.setVoice(chosen) != TextToSpeech.SUCCESS) return false
        localeTag = tag
        true
    }.getOrDefault(false)

    fun shutdown() { closed = true; isReady = false; stop(); runCatching { tts.shutdown() } }
}
