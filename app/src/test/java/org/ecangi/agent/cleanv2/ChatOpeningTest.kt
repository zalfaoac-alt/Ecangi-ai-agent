package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ChatOpeningTest {
    private val chats = listOf(ChatSession("a", "one", emptyList(), 1))

    @Test fun `a usual history is there at once and read on another thread`() {
        var reader: Thread? = null
        val opening = ChatOpening { reader = Thread.currentThread(); chats }
        assertEquals(chats, opening.within(5_000))
        assertNotSame(Thread.currentThread(), reader)
    }

    @Test fun `a slow history does not hold the screen and arrives whole later`() {
        val read = CountDownLatch(1)
        val opening = ChatOpening { read.await(10, TimeUnit.SECONDS); chats }
        val from = System.nanoTime()
        assertNull(opening.within(50))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from) < 2_000)
        read.countDown()
        assertEquals(chats, opening.wait())
        assertEquals(chats, opening.within(0))
    }

    @Test fun `an error while reading is never shown as an empty history`() {
        val opening = ChatOpening { throw IllegalStateException("broken") }
        assertThrows(IllegalStateException::class.java) { opening.wait() }
        assertThrows(IllegalStateException::class.java) { opening.within(1_000) }
    }
}
