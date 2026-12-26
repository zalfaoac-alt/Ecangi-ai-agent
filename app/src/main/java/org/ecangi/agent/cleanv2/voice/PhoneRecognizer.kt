package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Android's own recognizer behind [Recognizer]. Eagle gets words and loudness from it, never sound. */
internal class PhoneRecognizer(private val context: Context, private val onPhoneOnly: Boolean) : Recognizer {
    private val recognizer: SpeechRecognizer = when {
        VoiceSources.recognizer != null -> SpeechRecognizer.createSpeechRecognizer(context, VoiceSources.recognizer)
        onPhoneOnly && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else -> SpeechRecognizer.createSpeechRecognizer(context)
    }

    override fun listen(attempt: Attempt, tell: (Heard) -> Unit) {
        recognizer.setRecognitionListener(listener(tell))
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, attempt.tag)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, attempt.preferOffline)
            // Asks for patience at the end of a sentence; the session does not depend on it.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, PATIENCE_MS)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, PATIENCE_MS)
        runCatching { recognizer.startListening(intent) }
            .onFailure { tell(Heard.Failed(SpeechRecognizer.ERROR_CLIENT)) }
    }

    override fun finish() { runCatching { recognizer.stopListening() } }

    /**
     * The service is told to stop first and is let go a moment later. Letting go in the same moment can end the service
     * before it reads the message (seen on Android 15), and then it is never told that the microphone must close.
     */
    override fun close() {
        runCatching { recognizer.cancel() }
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { recognizer.destroy() } }, LET_GO_MS)
    }

    private fun listener(tell: (Heard) -> Unit) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = tell(Heard.Ready)
        override fun onBeginningOfSpeech() = tell(Heard.Speaking)
        override fun onRmsChanged(rmsdB: Float) = tell(Heard.Level(rmsdB))
        override fun onPartialResults(partialResults: Bundle?) = tell(Heard.Words(best(partialResults), false))
        override fun onResults(results: Bundle?) =
            tell(Heard.Words(best(results), true, sure(results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES))))
        override fun onError(error: Int) = tell(Heard.Failed(error))
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun best(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    companion object {
        /** Pure: how sure the first answer is. Zero and below mean "not told", not "surely wrong". */
        fun sure(scores: FloatArray?): Float? = scores?.firstOrNull()?.takeIf { it > 0f }

        private const val PATIENCE_MS = 3_000L
        private const val LET_GO_MS = 300L

        fun exists(context: Context): Boolean =
            VoiceSources.recognizer != null || SpeechRecognizer.isRecognitionAvailable(context)

        fun existsOnPhone(context: Context): Boolean = VoiceSources.recognizer != null ||
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }
}
