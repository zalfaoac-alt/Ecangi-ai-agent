package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** One local recognition attempt over a completed interruption. No live-mic retry can stand in for this clip. */
internal class RecordedVoiceRecognition(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var active: Session? = null

    data class Result(val text: String?, val inputConsumed: Boolean, val error: Int? = null) {
        fun acceptedText(): String? = text?.trim()?.takeIf { inputConsumed && error == null && it.isNotEmpty() }
    }

    private class Session(val engine: SpeechRecognizer, val pipe: CapturedAudioPipe, val complete: (Result) -> Unit) {
        val segments = mutableListOf<String>()
        var overflow = false
    }

    fun transcribe(pcm: ByteArray, languageTag: String, complete: (Result) -> Unit) =
        recognize(pcm, languageTag, VoiceSettings.recognition(context) == VoiceSettings.Recognition.LOCAL, 12_000, complete)

    /** The probe supplies only artificial silence and runs while Android reports system microphone mute. */
    fun probeSilence(languageTag: String, complete: (Result) -> Unit) =
        recognize(ByteArray(BargeIn.RATE * 2), languageTag, VoiceSyntheticSttProbe.systemMuted(context), 4_000, complete)

    private fun recognize(pcm: ByteArray, languageTag: String, allowed: Boolean, timeout: Long, complete: (Result) -> Unit) {
        stop()
        if (Build.VERSION.SDK_INT < 33 || !allowed) {
            pcm.fill(0)
            complete(Result(null, false))
            return
        }
        val engine = LocalRecognition.create(context) ?: run {
            pcm.fill(0)
            complete(Result(null, false, ContinuousRecognizer.LOCAL_UNAVAILABLE)); return
        }
        val pipe = runCatching { CapturedAudioPipe.open() }.getOrElse {
            pcm.fill(0)
            runCatching { engine.destroy() }
            complete(Result(null, false, SpeechRecognizer.ERROR_CLIENT))
            return
        }
        val session = Session(engine, pipe, complete)
        active = session
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe.read)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, BargeIn.RATE)
            .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        main.postDelayed({ finish(session, Result(null, session.pipe.drained(), SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) }, timeout)
        try {
            engine.setRecognitionListener(listener(session))
            engine.startListening(request)
            Thread({
                runCatching { pipe.write(pcm) }.onFailure {
                    main.post { finish(session, Result(null, false, SpeechRecognizer.ERROR_AUDIO)) }
                }
                pcm.fill(0)
            }, "eagle-local-interruption").apply { isDaemon = true }.start()
        } catch (_: Exception) {
            pcm.fill(0)
            finish(session, Result(null, false, SpeechRecognizer.ERROR_CLIENT))
        }
    }

    private fun finish(session: Session, result: Result) {
        if (session !== active) return
        stop()
        session.complete(result)
    }

    fun stop() {
        val session = active ?: return
        active = null
        main.removeCallbacksAndMessages(null)
        session.pipe.close()
        runCatching { session.engine.cancel() }
        runCatching { session.engine.destroy() }
    }

    private fun listener(session: Session) = object : RecognitionListener {
        private fun Bundle?.top() = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        override fun onSegmentResults(results: Bundle) {
            if (session !== active) return
            val text = results.top()?.takeIf(String::isNotBlank) ?: return
            if (session.segments.size < 32) session.segments.add(text) else session.overflow = true
        }
        override fun onEndOfSegmentedSession() {
            finish(session, Result(session.segments.joinToString(" ").takeUnless { session.overflow }, session.pipe.drained()))
        }
        override fun onResults(results: Bundle?) = finish(session, Result(results.top(), session.pipe.drained()))
        override fun onError(error: Int) = finish(session, Result(null, session.pipe.drained(), error))
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
