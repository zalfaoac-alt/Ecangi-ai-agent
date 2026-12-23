package org.ecangi.agent.iaaa.learning

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

/** Reproduction only (never merged): a lock that pauses the first writer right after it let the next one in. */
class LastStepReproductionTest {
    private class PausingLock : ReentrantLock() {
        val released = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        @Volatile var pause: Thread? = null
        override fun unlock() {
            super.unlock()
            if (Thread.currentThread() === pause) { released.countDown(); goOn.await() }
        }
    }

    @Test fun aWriterThatEndedDoesNotDeclareTheNextOneSettled() {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        LearningPermit.settle()
        val field = LearningPermit::class.java.getDeclaredField("lastStep")
        val base = unsafe.staticFieldBase(field); val offset = unsafe.staticFieldOffset(field)
        val lock = PausingLock(); val before = unsafe.getObject(base, offset)
        unsafe.putObject(base, offset, lock)
        val inB = CountDownLatch(1); val leaveB = CountDownLatch(1)
        try {
            val a = thread(start = false) { LearningPermit.gate(listOf(LearningPermit { true })).commit { } }
            lock.pause = a; a.start(); lock.released.await()
            val b = thread { LearningPermit.gate(listOf(LearningPermit { true })).commit { inB.countDown(); leaveB.await() } }
            inB.await()
            assertFalse(LearningPermit.settle())
            assertTrue(LearningPermit.unresolved.value)
            lock.goOn.countDown(); a.join()
            assertTrue("the second save is still in its last step", LearningPermit.unresolved.value)
            leaveB.countDown(); b.join()
        } finally { leaveB.countDown(); lock.goOn.countDown(); unsafe.putObject(base, offset, before) }
    }
}
