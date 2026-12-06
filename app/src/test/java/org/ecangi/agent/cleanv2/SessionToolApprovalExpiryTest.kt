package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class SessionToolApprovalExpiryTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun anUnansweredApprovalExpiresAndCannotAuthorizeANewRequest() = runTest {
        val gate = SessionToolApproval()
        val repeatedCall = NativeToolCall("reused-call", "save_to_file", "{}")
        val args = JSONObject().put("filename", "fixture.txt").put("content", "Synthetic fixture")
        val first = async(start = CoroutineStart.UNDISPATCHED) { gate.approved(repeatedCall, args) }
        val expired = checkNotNull(gate.pending.value)

        advanceTimeBy(5 * 60_000L - 1)
        runCurrent()
        assertEquals(expired, gate.pending.value)
        advanceTimeBy(1)
        runCurrent()
        assertTrue("The unanswered request must not stay live at its deadline", first.isCompleted)
        assertFalse(first.await())
        assertNull(gate.pending.value)

        val second = async(start = CoroutineStart.UNDISPATCHED) { gate.approved(repeatedCall, args) }
        val fresh = checkNotNull(gate.pending.value)
        assertNotEquals(expired.id, fresh.id)
        gate.decide(expired.id, true)
        runCurrent()
        assertFalse("The expired approval cannot grant the new request", second.isCompleted)
        gate.decide(fresh.id, true)
        assertTrue(second.await())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun lateAndQueuedDecisionsAreRejectedEvenIfTimeoutCallbackIsDelayed() = runTest {
        for (clickBeforeDeadline in listOf(false, true)) {
            val clock = TestTimeSource()
            val gate = SessionToolApproval(clock, { null }, { "" })
            val call = NativeToolCall("deadline-call", "save_to_file", "{}")
            val args = JSONObject().put("filename", "fixture.txt").put("content", "Synthetic fixture")
            val approval = async(start = CoroutineStart.UNDISPATCHED) { gate.approved(call, args) }
            val shown = checkNotNull(gate.pending.value)
            // Hold the dispatcher at time zero; advance only the approval clock.
            if (clickBeforeDeadline) gate.decide(shown.id, true)
            clock += 5.minutes
            assertEquals(shown, gate.pending.value)
            if (!clickBeforeDeadline) gate.decide(shown.id, true)
            runCurrent()
            assertTrue("Refusal must not depend on the delayed timeout callback", approval.isCompleted)
            assertFalse(approval.await())
            assertNull(gate.pending.value)
        }
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun backgroundAndClosedSurfacesCannotAuthorizeAQueuedOrStaleDecision() = runTest {
        var available = false
        val call = NativeToolCall("reused", "save_to_file", "{}")
        val args = JSONObject().put("filename", "fixture.txt").put("content", "Synthetic fixture")
        val old = SessionToolApproval(testScheduler.timeSource, { null }, { "" }, { available })
        val request = async(start = CoroutineStart.UNDISPATCHED) { old.approved(call, args) }
        val stale = requireNotNull(old.pending.value)
        old.decide(stale.id, true)
        runCurrent()
        assertFalse("An inactive surface's click is ignored without consuming the card", request.isCompleted)
        available = true
        old.decide(stale.id, true)
        available = false
        runCurrent()
        assertFalse("The decision arrived after the approving surface lost foreground", request.await())
        assertNull(old.pending.value)

        available = true
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { old.approved(call, args) }
        val closing = requireNotNull(old.pending.value)
        old.close()
        old.decide(closing.id, true)
        runCurrent()
        assertFalse(waiting.await())
        assertFalse("A destroyed surface cannot open another request", old.approved(call, args))
        assertNull(old.pending.value)

        val fresh = SessionToolApproval(testScheduler.timeSource, { null }, { "" }, { available })
        val replacement = async(start = CoroutineStart.UNDISPATCHED) { fresh.approved(call, args) }
        fresh.decide(stale.id, true)
        fresh.decide(closing.id, true)
        runCurrent()
        assertFalse(replacement.isCompleted)
        fresh.decide(requireNotNull(fresh.pending.value).id, true)
        assertTrue(replacement.await())
    }

}
