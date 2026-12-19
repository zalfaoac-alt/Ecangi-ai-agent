package org.ecangi.agent.voice.live

/** Bounded, generation-tagged PCM queue. Capture stays muted until hardware playback drains. */
internal class LivePlaybackQueue(private val limitBytes: Int = 2 * 1024 * 1024, private val primingBytes: Int = 0) {
    data class Packet(val generation: Long, val data: ByteArray)
    private val packets = ArrayDeque<Packet>()
    private var bytes = 0
    private var primed = false
    private var turnFinished = false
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
        turnFinished = false
        packets.addLast(Packet(generation, data))
        bytes += data.size
    }
    @Synchronized fun finishTurn() { turnFinished = true }

    @Synchronized fun poll(): Packet? {
        if (!primed && !turnFinished && bytes < primingBytes) return null
        return packets.removeFirstOrNull()?.also {
            primed = true
            bytes -= it.data.size
        }
    }

    @Synchronized fun rebuffer(epoch: Long) {
        if (generation == epoch && packets.isEmpty()) {
            primed = false
            turnFinished = false
        }
    }
    @Synchronized fun interrupt() {
        packets.clear(); bytes = 0
        primed = false; turnFinished = false
        generation++; muted = true
    }
    @Synchronized fun drained(epoch: Long) {
        if (generation == epoch && packets.isEmpty()) {
            rebuffer(epoch)
            muted = false
        }
    }
}
