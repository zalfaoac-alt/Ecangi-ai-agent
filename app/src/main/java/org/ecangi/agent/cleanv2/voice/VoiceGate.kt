package org.ecangi.agent.cleanv2.voice

/** Pure: whether the microphone may open now. Checked at every opening, not only by the button (VOI-18, VOI-19). */
internal object VoiceGate {
    data class State(
        val permitted: Boolean, val recognizer: Boolean, val strictLocal: Boolean, val onPhone: Boolean,
        val inCall: Boolean
    )

    fun refusal(state: State): VoiceText.Key? = when {
        !state.permitted -> VoiceText.Key.NO_PERMISSION
        !state.recognizer -> VoiceText.Key.NO_RECOGNIZER
        state.strictLocal && !state.onPhone -> VoiceText.Key.NOT_ON_PHONE
        state.inCall -> VoiceText.Key.IN_CALL
        else -> null
    }
}
