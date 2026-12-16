package org.ecangi.agent.iaaa.composio
import org.junit.Assert.*
import org.junit.Test
class ComposioFailureTest {
    @Test fun networkErrorDistinguishesTimeoutAndCancellation() {
        val timeout = ComposioFailure.network(true)
        assertEquals(ComposioError.NETWORK, timeout.code)
        assertTrue(timeout.timedOut)
        assertFalse(ComposioFailure.network(false).timedOut)
        assertNull(timeout.cause)
    }
}
