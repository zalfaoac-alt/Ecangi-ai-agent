package org.ecangi.agent.iaaa.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

/** AL-01-R1, supervisory audit of 2026-12-24: who may say that a save allowed before Stop has ended. No timing. */
class LastStepTest {
    /** Holds one thread right after it let the next one in: the interleaving the audit asked for. */
    private class PausingLock : ReentrantLock() {
        val released = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        @Volatile var pause: Thread? = null
        override fun unlock() {
            super.unlock()
            if (Thread.currentThread() === pause) { released.countDown(); goOn.await(HANG, TimeUnit.SECONDS) }
        }
    }

    /** One save whose last step was allowed and does not end until [finish]. */
    private class Hung(last: LastStep) {
        private val leave = CountDownLatch(1)
        private val inside = CountDownLatch(1)
        private val writer = thread {
            last.commit({ true }) { inside.countDown(); leave.await(HANG, TimeUnit.SECONDS) }
        }
        fun begun() = apply { assertTrue(inside.await(HANG, TimeUnit.SECONDS)) }
        fun finish() { leave.countDown(); writer.join() }
    }

    @Test fun aWriterThatEndedNeverDeclaresTheNextOneSettled() {
        val lock = PausingLock()
        val last = LastStep(WAIT, lock)
        val first = thread(start = false) { last.commit({ true }) {} }
        lock.pause = first
        first.start()
        assertTrue(lock.released.await(HANG, TimeUnit.SECONDS))
        val second = Hung(last).begun()
        assertFalse("the second is in its last step", last.settle())
        assertTrue(last.unresolved.value)
        lock.goOn.countDown()
        first.join()
        assertTrue("the first has gone on; the second still has not ended", last.unresolved.value)
        assertFalse(last.settle())
        second.finish()
        assertFalse(last.unresolved.value)
        assertTrue(last.settle())
    }

    /** Stop, resume, a new allowed save that hangs, Stop again: the end of the first is not the end of the second. */
    @Test fun aSecondStopWaitsForItsOwnSaveAndNotForTheEarlierOne() {
        val lock = PausingLock()
        val last = LastStep(WAIT, lock)
        val leave = CountDownLatch(1)
        val inside = CountDownLatch(1)
        val first = thread(start = false) {
            last.commit({ true }) { inside.countDown(); leave.await(HANG, TimeUnit.SECONDS) }
        }
        lock.pause = first
        first.start()
        assertTrue(inside.await(HANG, TimeUnit.SECONDS))
        assertFalse("first Stop", last.settle())
        leave.countDown()
        assertTrue(lock.released.await(HANG, TimeUnit.SECONDS))
        assertFalse("its own end is told before the next one is let in", last.unresolved.value)
        val second = Hung(last).begun()
        assertFalse("second Stop", last.settle())
        lock.goOn.countDown()
        first.join()
        assertTrue(last.unresolved.value)
        second.finish()
        assertFalse(last.unresolved.value)
    }

    @Test fun oneThatIsRefusedOrFailsLeavesNothingUnresolved() {
        val last = LastStep(WAIT)
        var ran = false
        assertFalse(last.commit({ false }) { ran = true })
        assertFalse(ran)
        assertTrue(last.commit({ true }) { ran = true })
        assertTrue(ran)
        assertEquals("disk", runCatching { last.commit({ true }) { error("disk") } }.exceptionOrNull()?.message)
        assertTrue(last.settle())
        assertFalse(last.unresolved.value)
    }

    @Test fun oneThatFailsAfterItHungIsOverToo() {
        val last = LastStep(WAIT)
        val leave = CountDownLatch(1)
        val inside = CountDownLatch(1)
        val writer = thread {
            runCatching {
                last.commit({ true }) { inside.countDown(); leave.await(HANG, TimeUnit.SECONDS); error("disk") }
            }
        }
        assertTrue(inside.await(HANG, TimeUnit.SECONDS))
        assertFalse(last.settle())
        leave.countDown()
        writer.join()
        assertFalse(last.unresolved.value)
        assertTrue(last.settle())
    }

    /** Many writers and many Stops: a Stop that reports complete is never followed by an earlier allowed effect. */
    @Test fun whateverTheOrderCompleteMeansThatNothingMoreTakesEffect() {
        val last = LastStep(WAIT)
        repeat(ROUNDS) {
            var allowed = true
            var effects = 0
            val lock = Any()
            val writers = List(WRITERS) {
                thread { last.commit({ synchronized(lock) { allowed } }) { synchronized(lock) { effects++ } } }
            }
            synchronized(lock) { allowed = false }
            while (!last.settle()) Thread.yield()
            val atReturn = synchronized(lock) { effects }
            writers.forEach { it.join() }
            assertEquals(atReturn, effects)
            assertFalse(last.unresolved.value)
        }
    }

    private companion object {
        const val HANG = 20L
        const val WAIT = 50L
        const val ROUNDS = 200
        const val WRITERS = 4
    }
}
