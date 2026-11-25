package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.widget.Toast
import org.ecangi.agent.R

/** Main-thread only. Each recognition attempt owns its recognizer and callback token. */
class VoiceInputSession(private val context: Context, private val stop: StopController) {
    companion object {
        internal fun recognitionUnavailable(available: Boolean): Int? =
            if (available) null else R.string.voice_recognition_unavailable
    }
    private val state = ReadAloudState()
    private var recognizer: SpeechRecognizer? = null

    fun start(onActive: (Boolean) -> Unit, onResult: (String) -> Unit, onError: () -> Unit) {
        stop()
        val unavailable = recognitionUnavailable(runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false))
        if (unavailable != null) {
            onActive(false)
            Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val id = state.begin()
        fun finish(result: String?, failed: Boolean) {
            if (!state.finish(id)) return
            stop.remove("voice")
            val old = recognizer
            recognizer = null
            runCatching { old?.destroy() }
            onActive(false)
            if (failed) onError() else if (!result.isNullOrBlank()) onResult(result)
        }
        try {
            val engine = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = engine
            engine.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) { finish(null, true) }
                override fun onResults(results: Bundle?) {
                    finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull(), false)
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            stop.register("voice") { stop(); onActive(false) }
            onActive(true)
            engine.startListening(VoiceHelper.createSpeechIntent())
        } catch (_: Exception) { finish(null, true) }
    }

    fun stop() {
        state.stop()
        stop.remove("voice")
        val old = recognizer
        recognizer = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }
}
