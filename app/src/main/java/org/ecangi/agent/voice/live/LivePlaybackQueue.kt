package org.ecangi.agent.voice.live

/** Bounded, generation-tagged PCM queue. Capture stays muted until hardware playback drains. */
internal class LivePlaybackQueue(private val limitBytes: Int = 2 * 1024 * 1024) {
    data class Packet(val generation: Long, val data: ByteArray)
    private val packets = ArrayDeque<Packet>()
    private var bytes = 0
    @Volatile var generation = 0L
        private set
    @Volatile var muted = false
        private set
    @Synchronized fun offer(data: ByteArray) {
        if (data.isEmpty()) return
        require(data.size % 2 == 0 && data.size <= limitBytes && bytes <= limitBytes - data.size) {
            "LIVE_PCM_QUEUE_OVERFLOW"
        }
        muted = true
        packets.addLast(Packet(generation, data))
        bytes += data.size
    }
    @Synchronized fun poll(): Packet? = packets.removeFirstOrNull()?.also { bytes -= it.data.size }
    @Synchronized fun interrupt() {
        packets.clear(); bytes = 0
        generation++; muted = true
    }
    @Synchronized fun drained(epoch: Long) {
        if (generation == epoch && packets.isEmpty()) muted = false
    }
}
