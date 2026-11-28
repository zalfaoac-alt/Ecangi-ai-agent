package org.ecangi.agent.cleanv2

import android.content.Context

/** Separates the conversation from the microphone and audio route so ownership can be regression-tested. */
internal interface VoiceCutIn {
    val finishingInterruption: Boolean
    fun prepare(): Boolean
    fun resetRoute()
    fun capture(onEvent: (InterruptCapture.Event) -> Unit, onMicError: () -> Unit)
    fun stop(onReleased: (() -> Unit)? = null)
}

internal class AndroidVoiceCutIn(private val context: Context, private val tts: TtsManager) : VoiceCutIn {
    private val microphone = BargeIn {}
    override val finishingInterruption get() = microphone.finishingInterruption
    override fun prepare() = CallPath.begin(context, tts)
    override fun resetRoute() = CallPath.end(context, tts)
    override fun capture(onEvent: (InterruptCapture.Event) -> Unit, onMicError: () -> Unit) =
        microphone.startRecorded(onEvent, onMicError)

    override fun stop(onReleased: (() -> Unit)?) = microphone.stop(onReleased)
}
