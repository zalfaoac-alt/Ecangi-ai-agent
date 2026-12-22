package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioFailureTest {
    @Test fun aNetworkFailureRemembersWhetherItTimedOut() {
        assertTrue(ComposioFailure.network(true).timedOut)
        assertFalse(ComposioFailure.network(false).timedOut)
        assertEquals(ComposioError.NETWORK, ComposioFailure.network(false).code)
    }

    @Test fun theMessageNamesTheErrorKindOnly() {
        assertEquals("Composio: RATE_LIMIT", ComposioFailure(ComposioError.RATE_LIMIT, 30L).message)
    }

    @Test fun networkErrorDistinguishesTimeoutAndCancellation() {
        val timeout = ComposioFailure.network(true)
        assertEquals(ComposioError.NETWORK, timeout.code)
        assertTrue(timeout.timedOut)
        assertFalse(ComposioFailure.network(false).timedOut)
        assertNull(timeout.cause)
    }
}
