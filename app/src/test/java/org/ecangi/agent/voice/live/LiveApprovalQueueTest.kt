package org.ecangi.agent.voice.live

import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withTimeoutOrNull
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

    @Test fun notificationApprovalCompletesTheMatchingRequest() = runTest {
        val queue = LiveApprovalQueue()
        val result = async { queue.request("title", "details", "yes") }
        runCurrent()

        val request = requireNotNull(queue.pending.value)
        assertTrue(queue.decide(request.id, true))
        assertTrue(result.await())
        assertNull(queue.pending.value)
    }

    @Test fun approvalFromAnExpiredNotificationCannotApproveTheNextRequest() = runTest {
        val queue = LiveApprovalQueue()
        val first = async { withTimeoutOrNull(100) { queue.request("first", "details", "yes") } }
        runCurrent()
        val expiredId = requireNotNull(queue.pending.value).id
        advanceTimeBy(100)
        assertNull(first.await())
        assertNull(queue.pending.value)

        val next = async { queue.request("next", "details", "yes") }
        runCurrent()
        val currentId = requireNotNull(queue.pending.value).id
        assertNotEquals(expiredId, currentId)
        assertFalse(queue.decide(expiredId, true))
        assertFalse(next.isCompleted)
        assertEquals(currentId, queue.pending.value?.id)

        assertTrue(queue.decide(currentId, false))
        assertFalse(next.await())
        assertNull(queue.pending.value)
    }

    /** Audit F-S02: a voice approval given after the time limit is refused. */
    @Test fun aVoiceDecisionAfterTheTimeLimitIsRefused() = runTest {
        var clock = 0L
        val q = LiveApprovalQueue(now = { clock })
        val answer = async { q.request("t", "m", "ok") }
        runCurrent()
        val id = requireNotNull(q.pending.value).id
        clock = org.ecangi.agent.iaaa.execution.ExecutionPolicy.PER_OPERATION_VALID_MS + 1
        assertFalse(q.decide(id, true))
        assertFalse(answer.await())
    }

    @Test fun aCallbackFromAnotherVoiceQueueCannotApproveTheCurrentDialog() = runTest {
        val first = LiveApprovalQueue()
        val second = LiveApprovalQueue()
        val a = async { first.request("old service", "preview one", "allow") }
        val b = async { second.request("new service", "preview two", "allow") }
        runCurrent()
        val stale = requireNotNull(first.pending.value).id
        val live = requireNotNull(second.pending.value).id
        assertNotEquals(stale, live)
        assertFalse(second.decide(stale, true))
        assertFalse(b.isCompleted)
        assertTrue(second.decide(live, true))
        assertTrue(b.await())
        first.cancel()
        assertFalse(a.await())
    }
}
