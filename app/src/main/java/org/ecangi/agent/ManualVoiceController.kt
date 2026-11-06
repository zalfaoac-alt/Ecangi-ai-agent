package org.ecangi.agent

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicLong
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
) : VoiceProvider {
    private val main = Handler(Looper.getMainLooper())
    private val mutable = MutableStateFlow(VoiceState.IDLE)
    override val state: StateFlow<VoiceState> = mutable
    private val mutableLevel = MutableStateFlow(0f)
    override val level: StateFlow<Float> = mutableLevel
    private var language = "ar-LB"
    private val generation = AtomicLong(0)
    @Volatile private var cancelled = false
    @Volatile private var transcriptionWorker: Thread? = null
    private val capture = ContinuousAudioCapture(context,
        onLevel = { if (!cancelled) mutableLevel.value = it },
        onComplete = { file, size ->
            if (cancelled) { file.delete(); mutable.value = VoiceState.IDLE }
            else if (size == 0L) { file.delete(); mutable.value = VoiceState.IDLE; onError("No microphone audio captured") }
            else {
                mutable.value = VoiceState.PROCESSING
                val selectedLanguage = language
                val session = generation.get()
                Thread({
                    try {
                        val result = GroqSpeechTranscriber().transcribe(file, readKey(), selectedLanguage) { cancelled || generation.get() != session || Thread.currentThread().isInterrupted }
                        main.post {
                            if (!cancelled && generation.get() == session) {
                                if (result.isNotBlank()) onText(result)
                                mutable.value = VoiceState.IDLE
                            }
                        }
                    } catch (e: Exception) {
                        main.post {
                            if (!cancelled && generation.get() == session) {
                                mutable.value = VoiceState.IDLE
                                onError(e.message ?: "Speech transcription failed")
                            }
                        }
                    } finally { file.delete() }
                }, "IgnacioTranscription").also { transcriptionWorker = it; it.start() }
            }
        },
        onError = { message -> mutable.value = VoiceState.IDLE; onError(message) }
    )

    override fun start(locale: String) {
        if (mutable.value != VoiceState.IDLE) return
        if (readKey().isBlank()) { onError("Save your Groq API key before voice transcription"); return }
        cancelled = false
        generation.incrementAndGet()
        mutableLevel.value = 0f
        language = locale
        if (capture.start()) mutable.value = VoiceState.LISTENING
    }

    override fun stop() {
        if (mutable.value == VoiceState.LISTENING) {
            mutable.value = VoiceState.PROCESSING
            mutableLevel.value = 0f
            capture.stop()
        }
    }

    override fun dispose() {
        cancelled = true
        generation.incrementAndGet()
        transcriptionWorker?.interrupt()
        capture.stop()
    }
}
