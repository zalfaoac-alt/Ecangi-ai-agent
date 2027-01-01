package org.ecangi.agent.iaaa.perf

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRoomTest {
    @After fun plenty() { MemoryRoom.free = { Long.MAX_VALUE } }

    @Test fun `a picture opens in full when there is room and smaller when there is not`() {
        MemoryRoom.free = { 2_000L * MB }
        assertEquals(24_000_000L, MemoryRoom.pixels(24_000_000))
        MemoryRoom.free = { 240L * MB }
        assertTrue(MemoryRoom.pixels(24_000_000) in 9_000_000..11_000_000)
        MemoryRoom.free = { 0 }
        assertEquals("still readable", MemoryRoom.LEAST, MemoryRoom.pixels(24_000_000))
        assertEquals("never more than was asked", 500_000L, MemoryRoom.pixels(500_000))
    }

    @Test fun `on a shortage everything is given back even when one of them fails`() {
        var given = 0
        MemoryRoom.onShortage { given++ }
        MemoryRoom.onShortage { error("cannot") }
        MemoryRoom.onShortage { given++ }
        assertTrue(MemoryRoom.release() >= 2)
        assertEquals(2, given)
    }

    @Test fun `a window that is only hidden is not a shortage`() {
        assertTrue(MemoryRoom.isShortage(10))
        assertTrue(MemoryRoom.isShortage(15))
        listOf(5, 20, 40, 60, 80).forEach { assertFalse("$it", MemoryRoom.isShortage(it)) }
    }

    private companion object { const val MB = 1024 * 1024 }
}
