package org.ecangi.agent.cleanv2

import android.content.Context
import android.speech.SpeechRecognizer
import android.widget.Toast
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.R

/** Main-thread only. Each recognition attempt owns its recognizer and callback token. */
class VoiceInputSession(private val context: Context, private val stop: StopController) {
    companion object {
        internal fun recognitionUnavailable(available: Boolean): Int? =
            if (available) null else R.string.voice_recognition_unavailable
    }
    private var recognizer: ContinuousRecognizer? = null

    /** Dictation without a time limit: every piece of speech goes to [onResult]; it ends only on stop(). */
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun start(onActive: (Boolean) -> Unit, onResult: (String) -> Unit, onError: (Int) -> Unit, onSpeaking: (Boolean) -> Unit = {}) {
        stop()
        val unavailable = recognitionUnavailable(runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false))
        if (unavailable != null) {
            onActive(false)
            Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val session = ContinuousRecognizer(context, onResult, { code ->
            stop.remove("voice")
            recognizer = null
            EagleAccessibilityService.instance?.pauseFloatingMic(false)
            onActive(false)
            onError(code)
        }, onSpeaking = onSpeaking)
        recognizer = session
        stop.register("voice") { stop(); onActive(false) }
        onActive(true)
        // The floating microphone gives the recognizer back first; starting at once would find it busy.
        if (EagleAccessibilityService.instance?.pauseFloatingMic(true) == true)
            main.postDelayed({ if (recognizer === session) session.start() }, 500)
        else session.start()
    }

    fun stop() {
        stop.remove("voice")
        val old = recognizer
        recognizer = null
        old?.stop()
        if (old != null) EagleAccessibilityService.instance?.pauseFloatingMic(false)
    }
}
