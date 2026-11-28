package org.ecangi.agent.cleanv2

import java.io.ByteArrayOutputStream

/** Keeps pre-roll and the rest of the same utterance until a VAD endpoint, within a hard memory limit. */
internal class InterruptCapture(
    leadFrames: Int = 40,
    private val silenceFrames: Int = 32,
    private val limit: Int = 400
) {
    sealed interface Event {
        data object Started : Event
        data class Complete(val pcm: ByteArray) : Event
        data object TooLong : Event
    }

    private val lead = PreRoll(leadFrames)
    private var buffer: ByteArrayOutputStream? = null
    private var end = 0
    private var count = 0

    fun frame(samples: ShortArray, size: Int, speech: Boolean, trigger: Boolean): Event? {
        val writing = buffer
        if (writing == null) {
            lead.add(samples, size)
            if (!trigger) return null
            buffer = ByteArrayOutputStream().also { it.write(lead.drain()) }
            return Event.Started
        }
        writing.write(PreRoll.bytes(samples, size))
        if (++count >= limit) return Event.TooLong
        end = if (speech) 0 else end + 1
        return if (end >= silenceFrames) Event.Complete(writing.toByteArray()) else null
    }

    fun clear() {
        lead.clear()
        buffer = null
    }
}
