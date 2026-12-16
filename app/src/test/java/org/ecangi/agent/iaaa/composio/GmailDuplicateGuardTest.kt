package org.ecangi.agent.iaaa.composio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
class GmailDuplicateGuardTest {
    @Test fun aDuplicateWarningHasAnInclusiveWindowAndCannotCrossExactPayloads() {
        GmailDuplicateGuard.clear()
        try {
            val now = 9_000_000L
            GmailDuplicateGuard.record("fixture-a", now)
            assertEquals("", GmailDuplicateGuard.warning("fixture-a", now - 1L, false))
            assertTrue(GmailDuplicateGuard.warning("fixture-a", now + 15 * 60_000L, false).isNotEmpty())
            assertEquals("", GmailDuplicateGuard.warning("fixture-a", now + 15 * 60_000L + 1L, false))
            assertEquals("", GmailDuplicateGuard.warning("fixture-b", now, true))
        } finally { GmailDuplicateGuard.clear() }
    }
}
