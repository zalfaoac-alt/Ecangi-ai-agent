package org.ecangi.agent.iaaa.composio

import java.util.concurrent.TimeUnit
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioConnectionHandoffTest {
    @Test fun expiredAndConsumedCardsCannotOpenAndOnlySameTurnMayDisplay() {
        var now = 100L
        val handoff = ComposioConnectionHandoff { now }
        val turn = LiveExecutionJournal()
        val url = "https://connect.example.test/test"
        assertTrue(handoff.offer(handoff.revision(), "gmail", url, turn))
        val expired = checkNotNull(handoff.connection.value)
        assertTrue(expired.belongsTo(turn))
        assertFalse(expired.belongsTo(LiveExecutionJournal()))
        now += TimeUnit.MINUTES.toNanos(5)
        assertNull(handoff.take(expired))
        assertNull(handoff.connection.value)
        assertTrue(handoff.offer(handoff.revision(), "gmail", url, turn))
        val fresh = checkNotNull(handoff.connection.value)
        assertEquals(url, handoff.take(fresh))
        assertNull(handoff.take(fresh))
    }

    @Test fun anOldRevisionCannotPublishOverAFreshCardAfterInvalidation() {
        val handoff = ComposioConnectionHandoff { 100 }
        val turn = LiveExecutionJournal()
        val old = handoff.revision()
        handoff.invalidate()
        assertFalse(handoff.isCurrent(old))
        assertTrue(handoff.offer(handoff.revision(), "gmail", "https://connect.example.test/new", turn))
        val fresh = checkNotNull(handoff.connection.value)
        assertFalse(handoff.offer(old, "gmail", "https://connect.example.test/old", turn))
        assertSame(fresh, handoff.connection.value)
        assertEquals("https://connect.example.test/new", handoff.take(fresh))
    }
}
