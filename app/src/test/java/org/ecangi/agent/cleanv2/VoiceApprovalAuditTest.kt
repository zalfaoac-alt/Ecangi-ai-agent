package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceApprovalAuditTest {
    @Test fun missingOrDeniedProofIsDetectedWithoutTreatingAReadAsApprovalBypass() {
        assertTrue(VoiceApprovalAudit.missingProof(required = true, confirmed = false, refused = false))
        assertTrue(VoiceApprovalAudit.missingProof(required = false, confirmed = false, refused = true))
        assertFalse(VoiceApprovalAudit.missingProof(required = true, confirmed = true, refused = false))
        assertFalse(VoiceApprovalAudit.missingProof(required = false, confirmed = false, refused = false))
    }
}
