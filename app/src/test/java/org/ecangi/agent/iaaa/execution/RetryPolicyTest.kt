package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.RetryPolicy.Kind
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    @Test fun failuresAreSortedByWhatTheyMean() {
        assertEquals(Kind.STOPPED, RetryPolicy.classify("STOPPED_BY_OWNER: Stop is on"))
        assertEquals(Kind.DENIED, RetryPolicy.classify("PERMISSION_DENIED: not asked"))
        assertEquals(Kind.RESOURCE, RetryPolicy.classify("java.net.UnknownHostException: Unable to resolve host"))
        assertEquals(Kind.TRANSIENT, RetryPolicy.classify("SocketTimeoutException: timeout"))
        assertEquals(Kind.TRANSIENT, RetryPolicy.classify("HTTP 429 rate limit"))
        assertEquals(Kind.PERMANENT, RetryPolicy.classify("HTTP 404 page not found"))
        // a website's refusal is not his
        assertEquals(Kind.PERMANENT, RetryPolicy.classify("403 access denied by the site"))
    }

    @Test fun waitsGrowAndAreCapped() {
        assertEquals(30_000L, RetryPolicy.delayMillis(1)); assertEquals(60_000L, RetryPolicy.delayMillis(2))
        assertEquals(120_000L, RetryPolicy.delayMillis(3));
            assertEquals(RetryPolicy.CAP_MILLIS, RetryPolicy.delayMillis(20))
        assertEquals(36_000L, RetryPolicy.delayMillis(1, jitter = 1.0))
        assertTrue((1..40).all { RetryPolicy.delayMillis(it, jitter = 1.0) in 30_000L..RetryPolicy.CAP_MILLIS })
    }

    @Test fun triesAreLimitedAndRefusalsNeverLoop() {
        assertEquals(Event.TRANSIENT_ERROR, RetryPolicy.eventFor(Kind.TRANSIENT, 1))
        assertEquals(Event.GIVE_UP, RetryPolicy.eventFor(Kind.TRANSIENT, RetryPolicy.MAX_ATTEMPTS))
        assertEquals(Event.NEEDS_APPROVAL, RetryPolicy.eventFor(Kind.DENIED, 1))
        assertEquals(Event.PAUSE, RetryPolicy.eventFor(Kind.STOPPED, 1))
        assertEquals(Event.RESOURCE_MISSING, RetryPolicy.eventFor(Kind.RESOURCE, 99))   // waiting does not use up tries
        assertEquals(Event.GIVE_UP, RetryPolicy.eventFor(Kind.PERMANENT, 1))
    }

    /** Audit P8-007: only the network wakes a task waiting for the network; other waits are rechecked by time. */
    @Test fun aWaitingTaskResumesOnlyWhenWhatItWaitsForIsBack() {
        assertTrue(RetryPolicy.resourceBack("UnknownHostException: api.x", networkUp = true, waitedMillis = 0))
        assertFalse(RetryPolicy.resourceBack("UnknownHostException: api.x", networkUp = false,
            waitedMillis = 99 * 60_000L))
        assertFalse(RetryPolicy.resourceBack("storage full (ENOSPC)", networkUp = true, waitedMillis = 60_000))
        assertTrue(RetryPolicy.resourceBack("storage full (ENOSPC)", networkUp = false,
            waitedMillis = RetryPolicy.RECHECK_MILLIS))
        assertFalse(RetryPolicy.resourceBack("accessibility service is off", networkUp = true, waitedMillis = 0))
    }
}
