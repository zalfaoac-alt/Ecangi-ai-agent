package org.ecangi.agent.cleanv2

import com.konovalov.vad.webrtc.VadWebRTC
import com.konovalov.vad.webrtc.config.FrameSize
import com.konovalov.vad.webrtc.config.Mode
import com.konovalov.vad.webrtc.config.SampleRate

/**
 * Is this 20 ms of sound a human voice? WebRTC's voice detector (Google, used in every WebRTC call; MIT-licensed
 * Android wrapper approved by the owner on 2026-11-27). Runs on the phone; sees numbers, keeps nothing.
 * If the native part cannot load, open() returns null and loudness alone is used, as before.
 */
class SpeechDetector private constructor(private val vad: VadWebRTC) : java.io.Closeable {
    companion object {
        fun open(): SpeechDetector? = runCatching {
            SpeechDetector(VadWebRTC(sampleRate = SampleRate.SAMPLE_RATE_16K, frameSize = FrameSize.FRAME_SIZE_320, mode = Mode.VERY_AGGRESSIVE))
        }.getOrNull()

        /** Pure: frames this detector expects (20 ms at 16 kHz) — the same as BargeIn's. */
        const val FRAME = 320
    }

    internal fun classify(frame: ShortArray): Boolean? =
        frame.takeIf { it.size == FRAME }?.let { runCatching { vad.isSpeech(it) }.getOrNull() }

    fun isSpeech(frame: ShortArray): Boolean = frame.size == FRAME && (classify(frame) ?: true)
    override fun close() = runCatching { vad.close() }.let { }
}
