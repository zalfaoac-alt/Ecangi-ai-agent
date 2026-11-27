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
    private var engine: SpeechRecognizer? = null
    private var failures = 0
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
        val old = engine
        engine = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }

    private fun intent() = VoiceHelper.createSpeechIntent().apply {
        removeExtra(RecognizerIntent.EXTRA_PROMPT)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L)
        if (preferOffline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    }

    private fun listen() {
        if (!running) return
        val current = engine ?: try {
            SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(listener); engine = it }
        } catch (_: Exception) { stop(); onFatal(SpeechRecognizer.ERROR_CLIENT); return }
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
            if (shouldRestart(error) && failures <= MAX_FAILURES) restart(if (isSilence(error)) 150 else 600, fresh = !isSilence(error))
            else { stop(); onFatal(error) }
        }
    }
}
