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
    fun supportsRecorded(): Boolean = false
    fun transcribe(pcm: ByteArray, languageTag: String, complete: (RecordedVoiceRecognition.Result) -> Unit) {
        pcm.fill(0)
        complete(RecordedVoiceRecognition.Result(null, false))
    }
    fun stop()
}

internal class AndroidVoiceRecognition(private val context: Context) : VoiceRecognition {
    private var current: ContinuousRecognizer? = null
    private val recorded = RecordedVoiceRecognition(context)

    override fun supportsRecorded() = android.os.Build.VERSION.SDK_INT >= 33 &&
        VoiceSettings.recognition(context) == VoiceSettings.Recognition.LOCAL && LocalRecognition.available(context)

    override fun transcribe(pcm: ByteArray, languageTag: String, complete: (RecordedVoiceRecognition.Result) -> Unit) {
        stop()
        recorded.transcribe(pcm, languageTag, complete)
    }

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
        recorded.stop()
    }
}
