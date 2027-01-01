package org.ecangi.agent.cleanv2

/**
 * The last second of microphone audio, kept in memory only while Eagle listens for a cut-in, so the first syllable
 * of «وقّف» is not lost when the recognizer takes over. Bounded, never written to storage, cleared after use. Pure.
 */
class PreRoll(private val frames: Int) {
    companion object {
        /** Pure: 16-bit samples as little-endian bytes (what a recognizer reading raw PCM expects). */
        fun bytes(samples: ShortArray, n: Int = samples.size): ByteArray = ByteArray(n * 2).also { b ->
            for (i in 0 until n) { b[2 * i] = (samples[i].toInt() and 0xff).toByte(); b[2 * i + 1] = ((samples[i].toInt() shr 8) and 0xff).toByte() }
        }
    }
    private val ring = ArrayDeque<ByteArray>()

    fun add(frame: ShortArray, n: Int = frame.size) { ring.addLast(bytes(frame, n)); while (ring.size > frames) ring.removeFirst() }

    /** Everything kept, oldest first, and the buffer emptied. */
    fun drain(): ByteArray {
        val out = java.io.ByteArrayOutputStream(); ring.forEach(out::write); ring.clear(); return out.toByteArray()
    }

    fun clear() = ring.clear()
    val size get() = ring.size
}
