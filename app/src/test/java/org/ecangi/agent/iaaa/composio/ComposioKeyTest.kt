package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ComposioKeyTest {
    @Test fun sessionScopeIsDeterministicAndSeparateForDifferentCredentials() {
        val a = ComposioKey.scope("synthetic-one")
        assertEquals(64, a.length)
        assertFalse(a.contains("synthetic"))
        assertEquals(a, ComposioKey.scope("synthetic-one"))
        assertNotEquals(a, ComposioKey.scope("synthetic-two"))
    }
}
