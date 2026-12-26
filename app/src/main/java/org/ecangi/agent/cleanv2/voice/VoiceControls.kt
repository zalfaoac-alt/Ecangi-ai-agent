package org.ecangi.agent.cleanv2.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The voice status every screen shows: what the microphone does, how loud it hears, or why voice could not start. */
object VoiceControls {
    private val line = MutableStateFlow("")
    private val microphone = MutableStateFlow(MicPhase.OFF)
    private val loudness = MutableStateFlow(0f)
    private val trouble = MutableStateFlow<VoiceText.Key?>(null)

    val message: StateFlow<String> = line
    internal val phase: StateFlow<MicPhase> = microphone
    /** 0..1 while the microphone is open. */
    internal val level: StateFlow<Float> = loudness
    internal val problem: StateFlow<VoiceText.Key?> = trouble

    fun set(text: String) { line.value = text }

    internal fun show(phase: MicPhase, lang: String) {
        microphone.value = phase
        loudness.value = 0f
        trouble.value = null
        set(VoiceText.line(phase, lang))
    }

    internal fun heardLevel(level: Float) { loudness.value = level }

    internal fun fail(key: VoiceText.Key, lang: String) {
        microphone.value = MicPhase.OFF
        loudness.value = 0f
        trouble.value = key
        set(VoiceText.text(key, lang))
    }

    /** He types: an old voice notice has done its work. An open microphone keeps its line. */
    internal fun typed() {
        if (microphone.value == MicPhase.OFF) { trouble.value = null; set("") }
    }
}
