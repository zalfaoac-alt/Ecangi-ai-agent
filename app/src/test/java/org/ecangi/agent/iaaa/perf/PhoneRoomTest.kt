package org.ecangi.agent.iaaa.perf

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class PhoneRoomTest {
    private val real = PhoneRoom.free
    @After fun back() { PhoneRoom.free = real }

    @Test fun `what does not fit beside the reserve is refused before it is written`() {
        PhoneRoom.free = { PhoneRoom.RESERVE + 100 }
        PhoneRoom.require(File("."), 100)
        assertThrows(PhoneRoom.Full::class.java) { PhoneRoom.require(File("."), 101) }
    }

    @Test fun `low space is said before it is gone`() {
        PhoneRoom.free = { PhoneRoom.LOW }
        assertFalse(PhoneRoom.low(File(".")))
        PhoneRoom.free = { PhoneRoom.LOW - 1 }
        assertTrue(PhoneRoom.low(File(".")))
    }

    @Test fun `a folder that is not made yet has the space of its parent`() {
        assertTrue(real(File("no/such/folder")) > 0)
    }

    @Test fun `a full phone is recognised in the errors of files and of the database`() {
        class SQLiteFullException : RuntimeException("database or disk is full (code 13)")
        assertTrue(PhoneRoom.isFull(PhoneRoom.Full()))
        assertTrue(PhoneRoom.isFull(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue(PhoneRoom.isFull(RuntimeException("save", SQLiteFullException())))
        assertFalse(PhoneRoom.isFull(IOException("Permission denied")))
        assertFalse(PhoneRoom.isFull(IllegalStateException()))
    }

    @Test fun `errors that point at each other do not hang the question`() {
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        assertEquals(false, PhoneRoom.isFull(a))
    }
}
