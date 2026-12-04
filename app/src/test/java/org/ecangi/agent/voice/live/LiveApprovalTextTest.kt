package org.ecangi.agent.voice.live

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveApprovalTextTest {
    @Test fun notificationOnlyInvitesInAppReviewAndCannotRenderRequestDetails() {
        assertEquals("طلب موافقة. افتح Eagle لمراجعة التفاصيل.", LiveApprovalText.pendingNotice())
    }
}
