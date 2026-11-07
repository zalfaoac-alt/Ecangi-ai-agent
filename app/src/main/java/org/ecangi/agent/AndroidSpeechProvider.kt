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
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("Android speech recognition service is not installed"); return
        }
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
                onError(if (languageUnavailable) "محرك الصوت المحلي لا يدعم العربية أو لم يتم تنزيل لغتها على هذا الهاتف. يرجى التبديل إلى Groq Whisper من الإعدادات." else "Android speech recognition error: $error")
                dispose()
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
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, locale)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
    }
    override fun stop() {
        if (mutableState.value == VoiceState.LISTENING) {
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
