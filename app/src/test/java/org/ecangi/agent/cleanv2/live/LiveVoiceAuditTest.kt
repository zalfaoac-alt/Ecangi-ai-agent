package org.ecangi.agent.cleanv2.live

import org.junit.Assert.*
import org.junit.Test

class LiveVoiceAuditTest {
    @Test fun transportErrorsUseExistingContentFreeAuditCodes() {
        assertEquals("AUTH", LiveVoiceAudit.code(LiveError.AUTH))
        assertEquals("RATE_LIMIT", LiveVoiceAudit.code(LiveError.QUOTA))
        assertEquals("STOPPED", LiveVoiceAudit.code(LiveError.STOPPED))
        assertNull(LiveVoiceAudit.code(null))
    }
}
