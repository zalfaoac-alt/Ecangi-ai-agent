package org.ecangi.agent.cleanv2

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Foreground opt-in, turn-taking voice. Every spoken command uses normal chat approval gates.
 * It records no audio itself; Android's selected recognition service handles speech.
 */
class VoiceConversationController(private val context: Context) {
    enum class Phase { OFF, LISTENING, THINKING, SPEAKING, READY }
    var phase by mutableStateOf(Phase.OFF)
        private set
    var status by mutableStateOf("Voice is off")
        private set
    val active get() = phase != Phase.OFF
    var onFinalTranscript: ((String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var waitingToSpeak: String? = null
    private var languageTag = "ar-LB"

    fun start(language: String) {
        if (active) { resume(); return }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            status = "Android speech recognition is not installed"
            return
        }
        languageTag = language
        phase = Phase.READY
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context).also { speech ->
                speech.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { if (active) status = "Listening…" }
                    override fun onBeginningOfSpeech() { if (active) status = "Listening…" }
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() { if (active) status = "Recognizing speech…" }
                    override fun onError(code: Int) {
                        if (!active) return
                        phase = Phase.READY
                        status = when (code) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                "No speech heard. Tap Speak to retry."
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                "Recognition connection failed. Tap Speak to retry."
                            else -> "Recognition error " + code + ". Tap Speak to retry."
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        if (!active) return
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim()?.take(3500).orEmpty()
                        if (spoken.isBlank()) {
                            phase = Phase.READY
                            status = "Nothing recognized. Tap Speak to retry."
                        } else {
                            phase = Phase.THINKING
                            status = "Ignacio is working…"
                            onFinalTranscript?.invoke(spoken)
                        }
                    }
                    override fun onPartialResults(results: Bundle?) {
                        if (!active) return
                        val partial = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (partial.isNotBlank()) status = partial.take(90)
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
            tts = TextToSpeech(context.applicationContext) { result ->
                main.post {
                    if (!active) return@post
                    ttsReady = result == TextToSpeech.SUCCESS
                    if (ttsReady) {
                        val languageResult = tts?.setLanguage(Locale.forLanguageTag(languageTag))
                        if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                            languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                            tts?.language = Locale.getDefault()
                        }
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(id: String?) = Unit
                            override fun onDone(id: String?) {
                                main.post { if (phase == Phase.SPEAKING) resume() }
                            }
                            override fun onError(id: String?) {
                                main.post {
                                    if (active) {
                                        phase = Phase.READY
                                        status = "Voice output unavailable. Answer remains on screen."
                                    }
                                }
                            }
                        })
                    }
                    val queued = waitingToSpeak
                    if (queued != null) {
                        waitingToSpeak = null
                        if (ttsReady) play(queued) else {
                            phase = Phase.READY
                            status = "Speech output unavailable. Read the answer on screen."
                        }
                    }
                }
            }
            resume()
        } catch (e: Exception) {
            stop()
            status = "Voice initialization error: " + e.javaClass.simpleName
        }
    }

    fun resume() {
        // A second startListening call during an active recognition turn can fail.
        if (!active || phase == Phase.LISTENING || phase == Phase.THINKING) return
        waitingToSpeak = null
        tts?.stop()
        val command = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            phase = Phase.LISTENING
            status = "Listening…"
            recognizer?.startListening(command)
        } catch (e: Exception) {
            phase = Phase.READY
            status = "Microphone unavailable: " + e.javaClass.simpleName
        }
    }

    fun speakAnswer(markdown: String) {
        if (!active) return
        val spoken = VoiceSpeechFormatter.toSpeech(markdown)
        if (spoken.isBlank()) {
            phase = Phase.READY
            status = "Answer displayed. Tap Speak to continue."
            return
        }
        phase = Phase.SPEAKING
        status = "Ignacio is speaking. Tap Speak to interrupt."
        if (!ttsReady) {
            waitingToSpeak = spoken
            return
        }
        play(spoken)
    }

    private fun play(text: String) {
        if (!active) return
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null,
            "ignacio-voice-" + System.nanoTime())
        if (result != TextToSpeech.SUCCESS) {
            phase = Phase.READY
            status = "Speech output unavailable. Answer displayed on screen."
        }
    }

    fun stop() {
        phase = Phase.OFF
        status = "Voice is off"
        waitingToSpeak = null
        recognizer?.cancel()
        tts?.stop()
    }

    fun shutdown() {
        stop()
        recognizer?.destroy()
        recognizer = null
        tts?.shutdown()
        tts = null
        ttsReady = false
    }
}

/** Spoken summary only: the complete documented answer remains visible in chat. */
object VoiceSpeechFormatter {
    fun toSpeech(markdown: String): String {
        val text = markdown.lineSequence()
            .filterNot {
                val line = it.trim()
                line.startsWith("|") || line.startsWith("---") ||
                    line.startsWith("http://") || line.startsWith("https://") ||
                    line.firstOrNull()?.code == 96
            }
            .map { it.trim().replace(Regex("^#{1,6}\\s+"), "") }
            .filter { it.isNotBlank() }
            .take(28).joinToString(". ")
            .replace(Regex("""\[([^\]]+)]\(https?://[^)]+\)"""), "$1")
            .replace(Regex("""\*\*([^*]+)\*\*"""), "$1")
            .replace(Regex("[*_]+"), "")
            .replace(96.toChar().toString(), "")
            .replace(Regex("\\s+"), " ").trim()
        if (text.length <= 2700) return text
        val stop = text.lastIndexOf('.', 2500).takeIf { it > 900 } ?: 2500
        val suffix = if (text.any { it in 'ء'..'ي' })
            ". التفاصيل الكاملة مكتوبة في المحادثة." else
            ". The full answer is available in the chat."
        return text.take(stop).trim() + suffix
    }
}
