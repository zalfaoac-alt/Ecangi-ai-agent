package org.ignacio.next.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.ignacio.next.core.IntentRouter
import java.util.Locale

/**
 * Foreground-only speech recognition and text-to-speech.
 * Spoken Arabic responses never fall back to an English voice.
 */
class VoiceBridge(private val context: Context,
    private val status: (String) -> Unit,
    private val onTranscript: (String) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognition: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private var session = false
    private var speaking = false
    private var languageTag = "ar-LB"

    fun start(language: String = "ar-LB") {
        stop()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            status("Android speech recognition is unavailable")
            return
        }
        languageTag = language
        session = true
        recognition = SpeechRecognizer.createSpeechRecognizer(context).also { speech ->
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { status("Listening…") }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { status("Recognizing…") }
                override fun onError(error: Int) {
                    if (session) status("Speech recognition error ${error}. Tap Talk to retry.")
                }
                override fun onResults(results: Bundle?) {
                    if (!session) return
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (text.isBlank()) status("No speech recognized")
                    else {
                        status("Ignacio is processing your request…")
                        onTranscript(text.take(4000))
                    }
                }
                override fun onPartialResults(results: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { result ->
                handler.post {
                    ttsReady = result == TextToSpeech.SUCCESS
                    if (!ttsReady) status("Text-to-speech unavailable on device")
                    pendingSpeech?.let {
                        pendingSpeech = null
                        speak(it)
                    }
                }
            }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { speaking = true }
                override fun onDone(utteranceId: String?) {
                    speaking = false
                    handler.post { if (session) listen() }
                }
                override fun onError(utteranceId: String?) {
                    speaking = false
                    handler.post { status("Speech output failed; written answer is available") }
                }
            })
        }
        listen()
    }

    private fun listen() {
        if (!session || speaking) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            recognition?.startListening(intent)
            status("Listening…")
        } catch (e: Exception) {
            status("Microphone unavailable: ${e.javaClass.simpleName}")
        }
    }

    fun speak(answer: String) {
        if (!session || answer.isBlank()) return
        if (!ttsReady) {
            pendingSpeech = answer
            return
        }
        val language = IntentRouter.responseLanguage(answer)
        val locale = if (language == "ar") Locale.forLanguageTag("ar") else Locale.US
        val engine = tts ?: return
        if (engine.isLanguageAvailable(locale) < TextToSpeech.LANG_AVAILABLE) {
            status(if (language == "ar")
                "الصوت العربي غير مثبت على الهاتف؛ الإجابة مكتوبة."
            else "English voice data missing; see the written answer.")
            return
        }
        engine.language = locale
        val safe = answer.lineSequence().filterNot { it.trim().startsWith("|") }
            .joinToString(" ").replace(Regex("[*#_]+"), "").take(2200)
        speaking = true
        status(if (language == "ar") "Ignacio يتحدث بالعربية…" else "Ignacio is speaking…")
        if (engine.speak(safe, TextToSpeech.QUEUE_FLUSH, null,
                "ignacio_next_voice") != TextToSpeech.SUCCESS) {
            speaking = false
            status("Voice playback failed; written answer is available")
        }
    }

    fun stop() {
        session = false
        speaking = false
        pendingSpeech = null
        recognition?.cancel()
        recognition?.destroy()
        recognition = null
        tts?.stop()
        status("Voice off")
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }
}
