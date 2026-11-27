package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.os.Handler
import android.os.Looper
import java.util.Locale

object VoiceHelper {
    internal const val ARABIC_LANGUAGE = "ar"

    fun createSpeechIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, ARABIC_LANGUAGE)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدث الآن...")
        }

    fun extractSpeechResult(data: Intent?): String? =
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
}

class TtsManager(context: Context) : TextToSpeech.OnInitListener {
    private val main = Handler(Looper.getMainLooper())
    private val state = ReadAloudState()
    private var completion: ((Boolean) -> Unit)? = null
    private var started: (() -> Unit)? = null
    private fun finish(id: String, failed: Boolean) {
        if (state.finish(id)) {
            val callback = completion
            completion = null
            callback?.invoke(failed)
        }
    }
    @Volatile private var isReady = false
    private val tts = TextToSpeech(context.applicationContext, this)

    override fun onInit(status: Int) {
        main.post { initialize(status) }
    }

    private fun initialize(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val listenerStatus = tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) { main.post { started?.invoke(); started = null } }
                override fun onDone(utteranceId: String) { main.post { finish(utteranceId, false) } }
                override fun onError(utteranceId: String) { main.post { finish(utteranceId, true) } }
                override fun onStop(utteranceId: String, interrupted: Boolean) {
                    main.post { finish(utteranceId, false) }
                }
            })
            if (listenerStatus == TextToSpeech.ERROR) return
            val arabic = tts.setLanguage(Locale("ar"))
            val supported = arabic != TextToSpeech.LANG_MISSING_DATA &&
                arabic != TextToSpeech.LANG_NOT_SUPPORTED
            val fallback = if (!supported) tts.setLanguage(Locale.getDefault()) else arabic
            isReady = fallback != TextToSpeech.LANG_MISSING_DATA &&
                fallback != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    /** [onStart] once, when the voice is first heard (used to start listening for a cut-in against its echo). */
    fun speak(text: String, onStart: () -> Unit = {}, onFinished: (Boolean) -> Unit = {}) {
        val id = state.begin()
        completion = onFinished; started = onStart
        if (!isReady || text.isBlank()) { finish(id, true); return }
        // Each language read by its own voice (Arabic, English, French); the last piece carries the turn's id.
        val parts = SpeechText.parts(text).ifEmpty { listOf(SpeechText.Part("ar", text)) }
        val status = runCatching {
            parts.mapIndexed { i, p ->
                voiceFor(p.lang)
                tts.speak(p.text, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, if (i == parts.lastIndex) id else "$id#$i")
            }.lastOrNull() ?: TextToSpeech.ERROR
        }.getOrDefault(TextToSpeech.ERROR)
        if (status == TextToSpeech.ERROR) { tts.stop(); finish(id, true) }   // never report "finished" while earlier parts still play
    }

    /** Switches to the language's voice when the phone has it; otherwise keeps the current one. */
    private fun voiceFor(lang: String) {
        val locale = when (lang) { "en" -> Locale.US; "fr" -> Locale.FRANCE; else -> Locale("ar") }
        // A language the phone has no voice for falls back to the Arabic voice (never the previous piece's language).
        tts.setLanguage(if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) locale else Locale("ar"))
    }

    fun stop() {
        state.stop(); started = null
        val callback = completion
        completion = null
        tts.stop()
        callback?.invoke(false)
    }

    fun shutdown() {
        isReady = false
        stop()
        tts.shutdown()
    }
}

internal fun readAloudError(lang: String): String = when (lang) {
    "ar" -> "تعذّرت القراءة الصوتية"
    "fr" -> "Lecture vocale indisponible"
    else -> "Read-aloud unavailable"
}
