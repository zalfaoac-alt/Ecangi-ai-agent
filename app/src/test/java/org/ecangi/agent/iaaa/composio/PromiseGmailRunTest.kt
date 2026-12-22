package org.ecangi.agent.iaaa.composio

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseGmailRunTest {
    @Test fun bindingIsStableAndCannotBeUsedAfterRevocation() {
        var active = true
        val scan = PromiseGmailRun { if (!active) throw CancellationException("Revoked") }
        scan.bind("coup_one")
        scan.bind("coup_one")
        assertEquals("coup_one", scan.account)
        assertTrue(runCatching { scan.bind("coup_two") }.exceptionOrNull() is IllegalStateException)
        active = false
        assertTrue(runCatching { scan.bind("coup_one") }.exceptionOrNull() is CancellationException)
    }

    @Test fun cursorsMustBeBoundedOpaqueStrings() {
        assertEquals("very-opaque==", PromiseGmailRun.validCursor("very-opaque=="))
        listOf(5, "", "line\nbreak", "x".repeat(1025)).forEach {
            assertNull(PromiseGmailRun.validCursor(it))
        }
    }
}
