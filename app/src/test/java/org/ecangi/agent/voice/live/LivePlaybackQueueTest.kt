package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LivePlaybackQueueTest {
    @Test fun micStaysMutedUntilTheHardwareDrainIsReported() {
        val q = LivePlaybackQueue()
        q.offer(byteArrayOf(1,2,3,4))
        assertTrue(q.muted)
        val packet = q.poll()!!
        assertTrue(q.muted)
        q.drained(packet.generation)
        assertFalse(q.muted)
    }
    @Test fun staleDrainCannotUnmuteAfterInterruptionAndNewAudio() {
        val q = LivePlaybackQueue()
        q.offer(byteArrayOf(1,2))
        val old = q.poll()!!
        q.interrupt()
        q.offer(byteArrayOf(3,4))
        q.drained(old.generation)
        assertTrue(q.muted)
        q.drained(q.generation)
        assertTrue(q.muted)
        q.poll()
        q.drained(q.generation)
        assertFalse(q.muted)
    }
    @Test(expected = IllegalArgumentException::class) fun queueOverflowIsExplicitNotSilent() {
        val q = LivePlaybackQueue(4)
        q.offer(byteArrayOf(1,2,3,4)); q.offer(byteArrayOf(5,6))
    }
    @Test fun shortTurnPlaysOnlyAfterPrimingOrServerCompletion() {
        val q = LivePlaybackQueue(primingBytes = 8)
        val short = byteArrayOf(1, 2, 3, 4)
        q.offer(short)
        assertNull(q.poll())
        q.finishTurn()
        assertArrayEquals(short, q.poll()!!.data)
        q.drained(q.generation)
        q.offer(short)
        assertNull(q.poll())
        q.offer(short)
        assertArrayEquals(short, q.poll()!!.data)
        assertArrayEquals(short, q.poll()!!.data)
    }
}
