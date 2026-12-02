package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LiveApprovalNoticeTest {
    @Test fun noPendingRequestMeansNoNotice() {
        assertNull(LiveApprovalNotice.plan(null))
    }

    @Test fun reviewUsesExactRequestIdWithoutExposingPrivateDetails() {
        val first = LiveApprovalQueue.Request(71, "PRIVATE_TITLE", "PRIVATE_CONTENT", "PRIVATE_ACTION")
        val second = first.copy(id = 72, message = "OTHER_PRIVATE_CONTENT")
        val a = requireNotNull(LiveApprovalNotice.plan(first))
        val b = requireNotNull(LiveApprovalNotice.plan(second))
        assertEquals(71L, a.requestId)
        assertEquals(72L, b.requestId)
        assertEquals(a.title, b.title)
        assertEquals(a.body, b.body)
        assertFalse((a.title + a.body + b.title + b.body).contains("PRIVATE"))
        assertNotEquals(a, b)
    }
}
