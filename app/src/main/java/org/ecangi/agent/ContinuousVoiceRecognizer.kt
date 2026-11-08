package org.ecangi.agent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect

enum class VoiceState { IDLE, LISTENING, PROCESSING }

/**
 * User-controlled dictation mode. Recognition services impose their own session limits.
 * All recognizer operations and state transitions run on the main looper.
 */
class ContinuousVoiceRecognizer(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onFailure: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val partialState = MutableStateFlow("")
    val partial: StateFlow<String> = partialState
    private val volumeState = MutableStateFlow(0f)
    val volume: StateFlow<Float> = volumeState
    private val meter = MicrophoneRmsMeter(context)
    private val meterScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(VoiceState.IDLE)
    val state: StateFlow<VoiceState> = mutableState
    private var recognizer: SpeechRecognizer? = null
    private var enabled = false
    private var locale = "ar-LB"
    private var generation = 0
    private var failures = 0
    private var watchdog: Runnable? = null
    private val restart = Runnable { if (enabled) openSession() }

    private fun main(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action()
        else handler.post(action)
    }

    fun start(language: String) { voiceScope.launch {
        partialState.value = ""
        if (enabled) return@launch
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onFailure("Speech recognition service is unavailable")
            return@launch
        }
        enabled = true
        meter.start()
        meterScope.launch { meter.volume.collect { measured -> if (enabled && measured > 0f) volumeState.value = measured } }
        locale = language
        failures = 0
        mutableState.value = VoiceState.LISTENING
        openSession()
    } }

    private fun clearWatchdog() {
        watchdog?.let { handler.removeCallbacks(it) }
        watchdog = null
    }

    private fun openSession() {
        if (!enabled) return
        handler.removeCallbacks(restart)
        clearWatchdog()
        generation++
        recognizer?.destroy()
        recognizer = null
        val token = generation
        val service = try { SpeechRecognizer.createSpeechRecognizer(context) }
            catch (e: Exception) { Log.e("VOICE_DEBUG", "Recognizer initialization failed", e); scheduleNext(1500L); return }
        recognizer = service
        service.setRecognitionListener(object : RecognitionListener {
            private fun current() = enabled && generation == token
            override fun onReadyForSpeech(params: Bundle?) {
                if (current()) failures = 0
            }
            override fun onBeginningOfSpeech() {
                if (current()) failures = 0
            }
            override fun onRmsChanged(rmsdB: Float) { if (current()) volumeState.value = rmsdB.coerceIn(0f, 12f) / 12f }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (!current()) return
                mutableState.value = VoiceState.PROCESSING
                val pending = Runnable {
                    if (current()) scheduleNext(250L)
                }
                clearWatchdog()
                watchdog = pending
                handler.postDelayed(pending, 4500L)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (!current()) return
                partialState.value = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
            }
            override fun onResults(results: Bundle?) {
                if (!current()) return
                clearWatchdog()
                val segment = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
                partialState.value = ""
                if (segment.isNotEmpty()) onText(segment)
                failures = 0
                scheduleNext(200L)
            }
            override fun onError(error: Int) {
                Log.e("VOICE_DEBUG", "Error: $error")
                if (!current()) return
                clearWatchdog()
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    abort("Microphone permission denied")
                    return
                }
                if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    failures = 0
                    scheduleNext(250L)
                } else {
                    failures++
                    scheduleNext((failures.coerceAtMost(5) * 500L).coerceAtMost(2500L))
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 0L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 0L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 0L)
        }
        try { service.startListening(request) }
        catch (e: Exception) { Log.e("VOICE_DEBUG", "Recognizer start failed", e); scheduleNext(1500L) }
    }

    private fun scheduleNext(delay: Long) {
        if (!enabled) return
        handler.removeCallbacks(restart)
        clearWatchdog()
        mutableState.value = VoiceState.LISTENING
        handler.postDelayed(restart, delay)
    }

    private fun abort(message: String) {
        stop()
        onFailure(message)
    }

    fun stop() = main {
        enabled = false
        generation++
        handler.removeCallbacks(restart)
        clearWatchdog()
        meter.stop()
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        partialState.value = ""
        volumeState.value = 0f
        mutableState.value = VoiceState.IDLE
    }
}
