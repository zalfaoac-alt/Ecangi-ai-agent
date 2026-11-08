package org.ecangi.agent

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Manual recording toggle: capture continues through silence; transcription starts on stop.
 * Recording stays on the capture worker, network on a separate worker, UI updates on main.
 */
class ManualVoiceController(
    context: Context,
    private val readKey: () -> String,
    private val onText: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val mutable = MutableStateFlow(VoiceState.IDLE)
    val state: StateFlow<VoiceState> = mutable
    private val mutableLevel = MutableStateFlow(0f)
    val level: StateFlow<Float> = mutableLevel
    private var language = "ar-LB"
    private var cancelled = false
    private val capture = ContinuousAudioCapture(context,
        onLevel = { mutableLevel.value = it },
        onComplete = { file, size ->
            if (cancelled) { file.delete(); mutable.value = VoiceState.IDLE }
            else if (size == 0L) { file.delete(); mutable.value = VoiceState.IDLE; onError("No microphone audio captured") }
            else {
                mutable.value = VoiceState.PROCESSING
                val selectedLanguage = language
                Thread({
                    try {
                        val result = GroqSpeechTranscriber().transcribe(file, readKey(), selectedLanguage)
                        main.post {
                            if (!cancelled && result.isNotBlank()) onText(result)
                            mutable.value = VoiceState.IDLE
                            if (result.isNotBlank()) file.delete()
                        }
                    } catch (e: Exception) {
                        main.post {
                            mutable.value = VoiceState.IDLE
                            if (!cancelled) onError("Speech transcription failed; recording retained: ${file.name}. ${e.message ?: ""}")
                        }
                    } finally { if (cancelled) file.delete() }
                }, "IgnacioTranscription").start()
            }
        },
        onError = { message -> mutable.value = VoiceState.IDLE; onError(message) }
    )

    fun start(locale: String) {
        if (mutable.value != VoiceState.IDLE) return
        if (readKey().isBlank()) { onError("Save your Groq API key before voice transcription"); return }
        cancelled = false
        mutableLevel.value = 0f
        language = locale
        if (capture.start()) mutable.value = VoiceState.LISTENING
    }

    fun stop() {
        if (mutable.value == VoiceState.LISTENING) {
            mutable.value = VoiceState.PROCESSING
            mutableLevel.value = 0f
            capture.stop()
        }
    }

    fun dispose() {
        cancelled = true
        capture.stop()
    }
}
