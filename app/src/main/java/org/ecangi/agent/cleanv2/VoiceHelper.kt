package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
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
    @Volatile private var isReady = false
    private val tts = TextToSpeech(context.applicationContext, this)

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val arabic = tts.setLanguage(Locale("ar"))
            val supported = arabic != TextToSpeech.LANG_MISSING_DATA &&
                arabic != TextToSpeech.LANG_NOT_SUPPORTED
            val fallback = if (!supported) tts.setLanguage(Locale.getDefault()) else arabic
            isReady = fallback != TextToSpeech.LANG_MISSING_DATA &&
                fallback != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    fun speak(text: String) {
        if (isReady && text.isNotBlank())
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ignacio_reply")
    }

    fun stop() { tts.stop() }

    fun shutdown() {
        isReady = false
        tts.stop()
        tts.shutdown()
    }
}
