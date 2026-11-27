package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Listens until the owner stops it: Android's recognizer ends after every pause, so each result is handed on
 * and listening starts again at once. Silence ("no match", "speech timeout") never ends the session; only
 * stop(), or a real failure (no permission, recognizer missing), does. Main thread only.
 */
class ContinuousRecognizer(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onFatal: (Int) -> Unit,
    /** The always-on floating microphone asks for recognition on the phone, not on Google's servers. */
    private val preferOffline: Boolean = false
) {
    companion object {
        private const val MAX_FAILURES = 8

        /** Pauses and transient errors restart listening; anything else ends it. */
        fun shouldRestart(error: Int): Boolean = error in setOf(
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, 11 /* SERVER_DISCONNECTED */)

        /** Errors that a request without "on the phone only" may avoid (no offline language pack, server side). */
        fun fallsBack(error: Int): Boolean = error in setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_SERVER, 12, 13)

        /** 12 = language not supported, 13 = language unavailable: retry in the phone's own language. */
        fun isLanguage(error: Int): Boolean = error == 12 || error == 13

        /** Pure: the language to try after the phone refused [current]. */
        fun nextLanguage(current: String?): String? = if (current == "ar-LB") "ar" else null

        /** Silence is not a failure; only real errors count towards giving up. */
        fun isSilence(error: Int): Boolean =
            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

        /** Each new piece of speech is added after what is already written, never replacing it. */
        fun append(current: String, chunk: String): String {
            val piece = chunk.trim()
            if (piece.isEmpty()) return current
            return if (current.isBlank()) piece else current.trimEnd() + " " + piece
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val beep = RecognizerBeep(context)
    private var engine: SpeechRecognizer? = null
    private var failures = 0
    /** Falls back step by step when the phone refuses: first the on-device request, then the fixed language. */
    private var offline = preferOffline
    /** "ar-LB" first; a phone without it falls back to "ar", then to its own language. */
    private var language: String? = "ar-LB"
    var running = false
        private set

    fun start() {
        if (running) return
        running = true
        failures = 0
        listen()
    }

    fun stop() {
        running = false
        main.removeCallbacksAndMessages(null)
        beep.restore()
        val old = engine
        engine = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }

    private fun intent() = VoiceHelper.createSpeechIntent().apply {
        removeExtra(RecognizerIntent.EXTRA_PROMPT)
        val tag = language
        if (tag != null) {  // Lebanese Arabic first; newer phones also switch to English or French when he does
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION", true)
            putExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES", arrayListOf(tag, "en-US", "fr-FR"))
            putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH", "balanced")
        } else removeExtra(RecognizerIntent.EXTRA_LANGUAGE)
        if (offline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        // Wait for him: a sentence ends after ~3 s of silence, not at the first breath (phones that honour it).
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2_500L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2_000L)
    }

    /** On-device recognition only when asked (privacy) — it is often weak for Arabic, so the caller may switch. */
    fun preferOffline(value: Boolean) { if (offline != value) { offline = value } }

    private fun listen() {
        if (!running) return
        val current = engine ?: try {
            SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(listener); engine = it }
        } catch (_: Exception) { stop(); onFatal(SpeechRecognizer.ERROR_CLIENT); return }
        beep.quiet()  // no "ding" on every restart
        try { current.startListening(intent()) } catch (_: Exception) { stop(); onFatal(SpeechRecognizer.ERROR_CLIENT) }
    }

    private fun restart(delayMs: Long, fresh: Boolean) {
        if (fresh) { val old = engine; engine = null; runCatching { old?.destroy() } }
        main.postDelayed({ listen() }, delayMs)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { failures = 0 }
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onResults(results: Bundle?) {
            if (!running) return
            failures = 0
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let(onText)
            restart(150, fresh = false)
        }
        override fun onError(error: Int) {
            if (!running) return
            if (!isSilence(error)) failures++
            when {
                shouldRestart(error) && failures <= MAX_FAILURES -> restart(if (isSilence(error)) 150 else 600, fresh = !isSilence(error))
                offline && fallsBack(error) -> { offline = false; restart(300, fresh = true) }
                language != null && isLanguage(error) -> { language = nextLanguage(language); restart(300, fresh = true) }
                else -> { stop(); onFatal(error) }
            }
        }
    }
}
