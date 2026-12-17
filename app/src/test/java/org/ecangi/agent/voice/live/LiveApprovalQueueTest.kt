package org.ecangi.agent.voice.live

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LiveApprovalQueueTest {
    @Test fun exactApprovalAndNoStaleApproval() = runTest {
        val q = LiveApprovalQueue()
        val work = async { q.request("title", "exact", "yes") }
        runCurrent()
        val id = q.pending.value!!.id
        assertFalse(q.decide(id + 1, true))
        assertFalse(work.isCompleted)
        assertTrue(q.decide(id, true))
        assertTrue(work.await())
        assertNull(q.pending.value)
        assertFalse(q.decide(id, true))
    }
    @Test fun cancellationDeniesAndClears() = runTest {
        val q = LiveApprovalQueue()
        val work = async { q.request("a", "b", "c") }
        runCurrent()
        q.cancel()
        assertFalse(work.await())
        assertNull(q.pending.value)
    }
    @Test fun secondConcurrentRequestCannotReplaceFirst() = runTest {
        val q = LiveApprovalQueue()
        val work = async { q.request("a", "first", "c") }
        runCurrent()
        assertFalse(q.request("a", "second", "c"))
        assertEquals("first", q.pending.value!!.message)
        q.cancel()
        assertFalse(work.await())
    }
}
