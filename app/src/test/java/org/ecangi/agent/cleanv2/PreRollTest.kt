package org.ecangi.agent.cleanv2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PreRollTest {
    @Test fun onlyTheLastSecondIsKeptAndThenCleared() {
        val r = PreRoll(3)
        repeat(5) { i -> r.add(ShortArray(2) { i.toShort() }) }
        assertEquals(3, r.size)
        val b = r.drain()
        assertEquals(12, b.size); assertEquals(2.toByte(), b[0])                    // frames 2, 3, 4 — oldest dropped
        assertEquals(0, r.size)                                                    // nothing kept after hand-off
    }

    @Test fun samplesBecomeLittleEndianBytes() {
        assertArrayEquals(byteArrayOf(0x34, 0x12, -1, -1), PreRoll.bytes(shortArrayOf(0x1234, -1)))
    }
}
