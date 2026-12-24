package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Tap-to-talk dictation with Android's own recognizer. Nothing is recorded unless the owner taps; no audio is kept. */
class VoiceInput(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)
    val listening: Boolean get() = recognizer != null

    /** Main thread only. [onHeard] gets the partial text while speaking and the final text at the end. */
    fun start(
        lang: String, onHeard: (text: String, final: Boolean) -> Unit,
        onFailure: (VoiceText.Key) -> Unit, onEnd: () -> Unit
    ) {
        stop()
        val created = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = created
        created.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) { onHeard(best(results), true); finish(onEnd) }
            override fun onPartialResults(partialResults: Bundle?) { onHeard(best(partialResults), false) }
            override fun onError(error: Int) { errorKey(error)?.let(onFailure); finish(onEnd) }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, VoiceText.recognitionTag(lang))
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        runCatching { created.startListening(intent) }.onFailure { finish(onEnd) }
    }

    fun stop() {
        recognizer?.let { runCatching { it.stopListening() }; runCatching { it.destroy() } }
        recognizer = null
    }

    private fun finish(onEnd: () -> Unit) { stop(); onEnd() }

    private fun best(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    companion object {
        /** The message the owner needs for a recognizer error code; null when nothing should be said (he cancelled). */
        fun errorKey(code: Int): VoiceText.Key? = when (code) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceText.Key.NO_PERMISSION
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceText.Key.NOTHING_HEARD
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER -> VoiceText.Key.NETWORK
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> VoiceText.Key.BUSY
            SpeechRecognizer.ERROR_CLIENT -> null
            else -> VoiceText.Key.TRY_AGAIN
        }
    }
}
