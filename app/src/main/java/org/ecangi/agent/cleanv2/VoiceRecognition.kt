package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.ParcelFileDescriptor

/** Voice conversation depends on recognition events, not a particular Android engine or cloud service. */
internal interface VoiceRecognition {
    data class Callbacks(
        val final: (String) -> Unit,
        val partial: (String) -> Unit,
        val speaking: (Boolean) -> Unit,
        val failure: (Int) -> Unit,
        val released: () -> Unit,
        val ready: (String, Boolean) -> Unit = { _, _ -> }
    )

    fun start(callbacks: Callbacks, source: ParcelFileDescriptor? = null)
    fun stop()
}

internal class AndroidVoiceRecognition(private val context: Context) : VoiceRecognition {
    private var current: ContinuousRecognizer? = null

    override fun start(callbacks: VoiceRecognition.Callbacks, source: ParcelFileDescriptor?) {
        stop()
        val session = ContinuousRecognizer(context, callbacks.final, callbacks.failure, onSpeaking = callbacks.speaking, onPartial = callbacks.partial,
            finalOnError = false, preferredLanguage = VoiceSettings.language(context).recognitionTag, onReady = callbacks.ready)
        session.onSourceDone = callbacks.released
        current = session
        session.start(source)
    }

    override fun stop() {
        val previous = current
        current = null
        previous?.stop()
    }
}
