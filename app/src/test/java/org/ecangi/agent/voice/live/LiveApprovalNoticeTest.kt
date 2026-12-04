package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LiveApprovalNoticeTest {
    @Test fun approvalAndTaskNoticesHaveSeparateIdentities() {
        assertNotEquals(LiveApprovalNotice.ID, LiveApprovalNotice.TASK_ID)
        assertEquals("إيجل — موافقة مطلوبة", LiveApprovalNotice.TITLE)
        assertTrue(LiveApprovalText.pendingNotice().contains("مراجعة"))
    }
}
