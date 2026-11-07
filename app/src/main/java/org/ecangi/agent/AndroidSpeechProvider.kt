package org.ecangi.agent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** System recognizer; availability and offline behavior depend on installed Android speech services. */
class AndroidSpeechProvider(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onError: (String) -> Unit
) : VoiceProvider {
    private var recognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var localeCandidates = emptyList<String>()
    private var candidateIndex = 0
    private var stopRequested = false
    private val mutableState = MutableStateFlow(VoiceState.IDLE)
    override val state: StateFlow<VoiceState> = mutableState
    private val mutableLevel = MutableStateFlow(0f)
    override val level: StateFlow<Float> = mutableLevel
    override fun start(locale: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { start(locale) }
            return
        }
        if (mutableState.value != VoiceState.IDLE) return
        localeCandidates = if (locale.startsWith("ar", ignoreCase = true)) listOf(locale, "ar", "ar-SA").distinct() else listOf(locale)
        candidateIndex = 0
        stopRequested = false
        startCandidate()
    }
    private fun startCandidate() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("Android speech recognition service is not installed"); return
        }
        recognizer?.destroy()
        val speech = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = speech
        speech.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { mutableState.value = VoiceState.LISTENING }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { mutableState.value = VoiceState.PROCESSING }
            override fun onError(error: Int) {
                mutableState.value = VoiceState.IDLE
                val languageUnavailable = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                if (!stopRequested && languageUnavailable && candidateIndex + 1 < localeCandidates.size) {
                    speech.destroy()
                    recognizer = null
                    candidateIndex++
                    mainHandler.post { startCandidate() }
                } else {
                    onError(when {
                        error == SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Please speak clearly and check the selected voice language in settings. / لم أفهم ما قلته، يرجى التحدث بوضوح أو التأكد من لغة الصوت."
                        languageUnavailable -> "The selected speech language is unavailable. Choose another voice language or Groq Whisper in Settings."
                        else -> "Speech recognition failed (code $error). Please retry."
                    })
                    dispose()
                }
            }
            override fun onResults(results: Bundle?) {
                val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!words.isNullOrEmpty()) onText(words.first())
                mutableState.value = VoiceState.IDLE
                dispose()
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        mutableState.value = VoiceState.LISTENING
        speech.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeCandidates[candidateIndex])
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeCandidates[candidateIndex])
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 60000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 60000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60000L)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
    }
    override fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) { mainHandler.post { stop() }; return }
        if (mutableState.value == VoiceState.LISTENING) {
            stopRequested = true
            mutableState.value = VoiceState.PROCESSING
            recognizer?.stopListening()
        }
    }
    override fun dispose() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dispose() }
            return
        }
        recognizer?.destroy()
        recognizer = null
        mutableState.value = VoiceState.IDLE
    }
}
