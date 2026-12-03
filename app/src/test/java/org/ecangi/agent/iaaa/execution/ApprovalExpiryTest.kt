package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalExpiryTest {
    /** Audit F-S02: every approval uses the same window, measured from when it was given. */
    @Test fun anApprovalIsValidOnlyInsideTheWindow() {
        assertTrue(ExecutionPolicy.approvalInTime(0, ExecutionPolicy.PER_OPERATION_VALID_MS))
        assertFalse(ExecutionPolicy.approvalInTime(0, ExecutionPolicy.PER_OPERATION_VALID_MS + 1))
    }
}
