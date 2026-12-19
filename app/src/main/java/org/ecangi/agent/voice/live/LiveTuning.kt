package org.ecangi.agent.voice.live

/**
 * Turn-taking values sent to Gemini Live. Previous values: Google defaults (silence about 800 ms, then 1500 ms,
 * prefix padding 0, interruptions switched off by this app). A pause inside a sentence must not end the
 * owner's turn, and speaking over Eagle must stop its speech.
 */
internal object LiveTuning {
    const val START_SENSITIVITY_LOW = true
    const val END_SENSITIVITY_LOW = true
    const val PREFIX_PADDING_MS = 40
    // Preserve the reported 3 s mid-sentence pause. This is acoustic, not semantic endpointing.
    const val SILENCE_DURATION_MS = 3500
    const val INTERRUPTIONS = true

    fun describe() = "silence=${SILENCE_DURATION_MS}ms prefix=${PREFIX_PADDING_MS}ms interrupt=$INTERRUPTIONS"
}
