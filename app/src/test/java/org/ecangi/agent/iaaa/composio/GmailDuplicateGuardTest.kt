package org.ecangi.agent.iaaa.composio

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailDuplicateGuardTest {
    @After fun reset() = GmailDuplicateGuard.clear()

    @Test fun anIdenticalWriteInsideFifteenMinutesIsFlaggedAndALaterOneIsNot() {
        GmailDuplicateGuard.clear()
        GmailDuplicateGuard.record("k", 1_000L)
        assertTrue(GmailDuplicateGuard.warning("k", 1_000L + 5 * 60_000L, false).contains("5 minute"))
        assertTrue(GmailDuplicateGuard.warning("k", 1_000L + 5 * 60_000L, true).isNotEmpty())
        assertEquals("", GmailDuplicateGuard.warning("k", 1_000L + 16 * 60_000L, false))
        assertEquals("", GmailDuplicateGuard.warning("other", 2_000L, false))
    }
}
