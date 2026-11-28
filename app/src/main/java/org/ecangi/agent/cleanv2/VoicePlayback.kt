package org.ecangi.agent.cleanv2

/** Session playback can be tested independently of the speech engine. Android playback uses installed voices. */
internal interface VoicePlayback {
    val localeTag: String?
    fun play(response: VoiceResponse, onStart: () -> Unit, onFinished: (Boolean) -> Unit)
    fun stop()
}

internal class AndroidVoicePlayback(private val manager: TtsManager) : VoicePlayback {
    override val localeTag get() = manager.localeTag

    override fun play(response: VoiceResponse, onStart: () -> Unit, onFinished: (Boolean) -> Unit) =
        manager.speak(response.spoken, onStart = onStart, language = response.language, onFinished = onFinished)

    override fun stop() = manager.stop()
}
