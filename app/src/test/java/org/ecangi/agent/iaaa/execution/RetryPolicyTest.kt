package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.RetryPolicy.Kind
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.junit.Assert.*
import org.junit.Test

class RetryPolicyTest {
    @Test fun failuresAreSortedByWhatTheyMean() {
        assertEquals(Kind.STOPPED, RetryPolicy.classify("STOPPED_BY_OWNER: Stop is on"))
        assertEquals(Kind.DENIED, RetryPolicy.classify("PERMISSION_DENIED: not asked"))
        assertEquals(Kind.RESOURCE, RetryPolicy.classify("java.net.UnknownHostException: Unable to resolve host"))
        assertEquals(Kind.TRANSIENT, RetryPolicy.classify("SocketTimeoutException: timeout"))
        assertEquals(Kind.TRANSIENT, RetryPolicy.classify("HTTP 429 rate limit"))
        assertEquals(Kind.PERMANENT, RetryPolicy.classify("HTTP 404 page not found"))
        assertEquals(Kind.PERMANENT, RetryPolicy.classify("403 access denied by the site"))   // a website's refusal is not his
    }

    @Test fun waitsGrowAndAreCapped() {
        assertEquals(30_000L, RetryPolicy.delayMillis(1)); assertEquals(60_000L, RetryPolicy.delayMillis(2))
        assertEquals(120_000L, RetryPolicy.delayMillis(3)); assertEquals(RetryPolicy.CAP_MILLIS, RetryPolicy.delayMillis(20))
        assertEquals(36_000L, RetryPolicy.delayMillis(1, jitter = 1.0))
    }

    @Test fun triesAreLimitedAndRefusalsNeverLoop() {
        assertEquals(Event.TRANSIENT_ERROR, RetryPolicy.eventFor(Kind.TRANSIENT, 1))
        assertEquals(Event.GIVE_UP, RetryPolicy.eventFor(Kind.TRANSIENT, RetryPolicy.MAX_ATTEMPTS))
        assertEquals(Event.NEEDS_APPROVAL, RetryPolicy.eventFor(Kind.DENIED, 1))
        assertEquals(Event.PAUSE, RetryPolicy.eventFor(Kind.STOPPED, 1))
        assertEquals(Event.RESOURCE_MISSING, RetryPolicy.eventFor(Kind.RESOURCE, 99))   // waiting does not use up tries
        assertEquals(Event.GIVE_UP, RetryPolicy.eventFor(Kind.PERMANENT, 1))
    }
}
