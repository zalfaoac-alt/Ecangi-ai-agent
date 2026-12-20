package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate

class PromiseIdentityTest {
    @Test fun calendarIdentityAndExactSourceHaveDifferentJobs() {
        val first = PromiseRecord("p1", PromiseKind.OWED_BY_OWNER, "Peer", "peer@example.test",
            "I will send it tomorrow.", LocalDate.parse("2026-12-22"), "thread_1", "message_a",
            "I will send it tomorrow.", 1L)
        val otherDate = first.copy(due = LocalDate.parse("2026-12-29"), sourceMessageId = "message_b")
        val sameSource = first.copy(due = null, id = "different")
        assertNotEquals(PromiseIdentity.dedupeKey(first), PromiseIdentity.dedupeKey(otherDate))
        assertEquals(PromiseIdentity.sourceKey(first), PromiseIdentity.sourceKey(sameSource))
        assertNotEquals(PromiseIdentity.restoreIdentity(first), PromiseIdentity.restoreIdentity(otherDate))
    }
}
