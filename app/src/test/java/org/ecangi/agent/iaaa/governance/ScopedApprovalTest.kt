package org.ecangi.agent.iaaa.governance

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ScopedApprovalTest {
    private val first = ApprovalScope.ToolCall("provider-call", "tool", approvalFingerprint("original"))
    private val next = first.copy(argumentDigest = approvalFingerprint("different"))

    @Test fun snapshotIsReturnedOnlyForTheExactLocalIdAndOnlyOnce() = runTest {
        val s = ScopedApprovalSlot<String, String>({ testScheduler.currentTime }, 100)
        val waiting = async { s.request("local-A", first, "first card") }
        runCurrent()
        assertEquals("first card", s.pending.value)
        assertFalse(s.decide(first.providerCallId, true))
        assertNull(s.request("local-B", next, "second card"))
        assertTrue(s.decide("local-A", true))
        assertFalse(s.decide("local-A", true))
        val snapshot = requireNotNull(waiting.await())
        assertEquals("local-A", snapshot.id)
        assertEquals(first, snapshot.scope)
        assertEquals(0L, snapshot.issuedAt)
        assertNull(s.pending.value)
    }

    @Test fun noDecisionTimesOutAndALateDecisionCannotApproveAReplacement() = runTest {
        val s = ScopedApprovalSlot<String, String>({ testScheduler.currentTime }, 100)
        val waiting = async { s.request("local-A", first, "first") }
        runCurrent()
        advanceTimeBy(100)
        runCurrent()
        assertNull(waiting.await())
        assertNull(s.pending.value)
        val second = async { s.request("local-B", next, "second") }
        runCurrent()
        assertFalse(s.decide("local-A", true))
        assertFalse(second.isCompleted)
        assertTrue(s.decide("local-B", false))
        assertNull(second.await())
    }

    @Test fun coroutineCancellationClearsAndCancellationOfAnApprovedButUnconsumedDecisionRefuses() = runTest {
        val s = ScopedApprovalSlot<Long, String>({ testScheduler.currentTime }, 100)
        val waiting = async { s.request(1L, first, "first") }
        runCurrent()
        waiting.cancelAndJoin()
        assertNull(s.pending.value)
        val second = async { s.request(2L, next, "second") }
        runCurrent()
        assertTrue(s.decide(2L, true))
        s.cancel()
        runCurrent()
        assertNull(second.await())
        assertNull(s.pending.value)
    }

    @Test fun elapsedTimeMovingBackwardsCannotExtendAnApproval() = runTest {
        var clock = 1000L
        val s = ScopedApprovalSlot<Long, String>({ clock }, 100)
        val pending = async { s.request(1L, first, "card") }
        runCurrent()
        clock -= 1
        assertFalse(s.decide(1L, true))
        assertNull(pending.await())
    }

    @Test fun fieldsAreFingerprintedWithTheirBoundaries() {
        assertNotEquals(approvalFingerprint("a", "bc"), approvalFingerprint("ab", "c"))
        assertNotEquals(approvalFingerprint("a"), approvalFingerprint("a", ""))
    }
}
