package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class DirectMailboxTest {
    /** The pair published in Google's IMAP documentation style: same number, decimal on the server, hex in the API. */
    @Test fun identifiersConvertBothWays() {
        assertEquals("11bdeef0d5bc4d91".length, GmailId.fromServer(1278455344230334865L).length)
        assertEquals(1278455344230334865L, GmailId.toServer(GmailId.fromServer(1278455344230334865L)))
        assertEquals(-1L, GmailId.toServer("ffffffffffffffff"))
    }

    @Test fun anythingElseIsNotFound() {
        listOf("latest", "", "12345678901234567").forEach {
            val failure = assertThrows(ComposioFailure::class.java) { GmailId.toServer(it) }
            assertEquals(ComposioError.NOT_FOUND, failure.code)
        }
    }

    @Test fun stopReturnsAtOnceAndNothingIsSentAfterIt() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val sent = AtomicBoolean()
        var stopped: Throwable? = null
        val caller = Thread {
            stopped = runCatching {
                Detached.run { halted ->
                    started.countDown()
                    release.await()
                    if (!halted()) sent.set(true)
                    finished.countDown()
                }
            }.exceptionOrNull()
        }
        caller.start()
        assertTrue(started.await(5, TimeUnit.SECONDS))
        caller.interrupt()
        caller.join(5_000)   // the mail server has not answered yet
        assertFalse(caller.isAlive)
        assertTrue(stopped is InterruptedException)
        release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertFalse(sent.get())
    }

    @Test fun resultsAndFailuresComeBackUnchanged() {
        assertEquals(7, Detached.run { 7 })
        assertEquals(ComposioError.AUTH, assertThrows(ComposioFailure::class.java) {
            Detached.run { throw ComposioFailure(ComposioError.AUTH) }
        }.code)
    }
}
