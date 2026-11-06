package org.ecangi.agent

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Bundle

/**
 * Explicitly user-controlled multi-session dictation. Android recognition services
 * may impose session limits; restart occurs only after a terminal callback.
 */
class ContinuousVoiceRecognizer(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onState: (Boolean) -> Unit,
    private val onFailure: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var locale = "ar-LB"
    private var retryCount = 0
    private var generation = 0
    private val restart = Runnable { if (active) startSession() }
    private var endWatchdog: Runnable? = null

    fun start(language: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { start(language) }
            return
        }
        if (active) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onFailure("Speech recognition service is unavailable")
            return
        }
        locale = language
        active = true
        retryCount = 0
        onState(true)
        startSession()
    }

    private fun startSession() {
        if (!active) return
        handler.removeCallbacks(restart)
        endWatchdog?.let { handler.removeCallbacks(it) }
        endWatchdog = null
        recognizer?.destroy()
        recognizer = null
        val session = ++generation
        val service = try { SpeechRecognizer.createSpeechRecognizer(context) }
            catch (e: Exception) { fail(e.message ?: "Cannot initialize speech service"); return }
        recognizer = service
        service.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (active && session == generation) retryCount = 0 }
            override fun onBeginningOfSpeech() { retryCount = 0 }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                val watchdog = Runnable {
                    if (active && session == generation) scheduleRestart(250L)
                }
                endWatchdog?.let { handler.removeCallbacks(it) }
                endWatchdog = watchdog
                handler.postDelayed(watchdog, 4500L)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                // Partial hypotheses are not appended: only finalized results avoid duplicate text.
            }
            override fun onResults(results: Bundle?) {
                val finalText = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (!active || session != generation) return
                if (finalText.isNotBlank()) onText(finalText)
                retryCount = 0
                scheduleRestart(250L)
            }
            override fun onError(error: Int) {
                if (!active || session != generation) return
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail("Microphone permission denied")
                    SpeechRecognizer.ERROR_CLIENT -> scheduleRestart(600L)
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(350L)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> scheduleRestart(900L)
                    else -> {
                        retryCount++
                        if (retryCount >= 5) fail("Speech service error: $error")
                        else scheduleRestart((retryCount * 750L).coerceAtMost(3000L))
                    }
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 15000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 15000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10000L)
        }
        try { service.startListening(intent) } catch (e: Exception) { fail(e.message ?: "Speech service failed") }
    }

    private fun scheduleRestart(delay: Long) {
        if (!active) return
        handler.removeCallbacks(restart)
        endWatchdog?.let { handler.removeCallbacks(it) }
        endWatchdog = null
        handler.postDelayed(restart, delay)
    }

    private fun fail(message: String) {
        stop()
        onFailure(message)
    }

    fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { stop() }
            return
        }
        active = false
        generation++
        handler.removeCallbacks(restart)
        endWatchdog?.let { handler.removeCallbacks(it) }
        endWatchdog = null
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        onState(false)
    }
}
