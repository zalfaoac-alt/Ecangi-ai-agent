package org.ecangi.agent

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Serializes recording and transcription in one structured coroutine job. */
class ManualVoiceController(
    context: Context,
    private val readKey: () -> String,
    private val onText: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val capture = ContinuousAudioCapture(context.applicationContext)
    private val androidSpeech = ContinuousVoiceRecognizer(context.applicationContext, onText, onError)
    private var usingAndroidSpeech = false
    private val mutable = MutableStateFlow(VoiceState.IDLE)
    val state: StateFlow<VoiceState> = mutable
    private val mutableLevel = MutableStateFlow(0f)
    val level: StateFlow<Float> = mutableLevel
    private var session: Job? = null
    private var disposed = false
    init {
        scope.launch { androidSpeech.state.collect { if (usingAndroidSpeech) mutable.value = it } }
        scope.launch { androidSpeech.volume.collect { if (usingAndroidSpeech) mutableLevel.value = it } }
    }


    fun start(locale: String) {
        if (disposed || mutable.value != VoiceState.IDLE || session?.isActive == true) return
        // Do not read credentials on the UI thread: the key is read on Dispatchers.IO.
        mutable.value = VoiceState.PROCESSING
        session = scope.launch {
            var pcm: File? = null
            try {
                val key = withContext(Dispatchers.IO) { readKey() }
                if (key.isBlank()) {
                    usingAndroidSpeech = true
                    androidSpeech.start(locale)
                    return@launch
                }
                usingAndroidSpeech = false
                val recorded = capture.record(
                    onStarted = { withContext(Dispatchers.Main.immediate) {
                        if (!disposed) mutable.value = VoiceState.LISTENING
                    } },
                    onLevel = { value -> mutableLevel.value = value }
                )
                pcm = recorded
                mutable.value = VoiceState.PROCESSING
                mutableLevel.value = 0f
                val transcript = withContext(Dispatchers.IO) {
                    GroqSpeechTranscriber().transcribe(recorded, key, locale)
                }
                if (transcript.isBlank()) {
                    onError("Transcription returned no text; audio retained: ${pcm.name}")
                } else {
                    onText(transcript)
                    recorded.delete()
                }
            } catch (e: CancellationException) {
                // Preserve completed PCM for recovery; never publish callbacks after cancellation.
                throw e
            } catch (e: Exception) {
                onError("Voice failed: ${e.message ?: "Unknown error"}" +
                    (if (pcm?.exists() == true) "; recording retained: ${pcm.name}" else ""))
            } finally {
                if (!usingAndroidSpeech) {
                    mutableLevel.value = 0f
                    mutable.value = VoiceState.IDLE
                }
            }
        }
    }

    fun stop() {
        if (usingAndroidSpeech) {
            androidSpeech.stop()
            usingAndroidSpeech = false
            mutable.value = VoiceState.IDLE
            mutableLevel.value = 0f
            return
        }
        if (mutable.value == VoiceState.LISTENING) {
            mutable.value = VoiceState.PROCESSING
            capture.stop()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        capture.stop()
        androidSpeech.stop()
        session?.cancel()
        scope.cancel()
    }
}
