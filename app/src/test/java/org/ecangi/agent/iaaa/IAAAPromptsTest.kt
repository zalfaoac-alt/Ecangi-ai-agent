package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IAAAPromptsTest {
    @Test fun extractedSystemInstructionPreservesAllThreeTypesAndStrictEvidenceContract() {
        val arr = IAAAPrompts.systemMessages()
        assertEquals(1, arr.length())
        val prompt = arr.getJSONObject(0).getString("content")
        assertTrue(prompt.contains("ONLY a JSON array of objects"))
        assertTrue(prompt.contains("Copy quote verbatim from one contiguous span"))
        assertTrue(prompt.contains("at least 20 characters"))
        assertTrue(prompt.contains("two independent primary sources"))
        assertTrue(prompt.contains("\"type\":\"analysis\""))
        assertTrue(prompt.contains("Do not perform external actions or modify user data without approval."))
    }
    @Test fun movedRetryTextRetainsExactValidationConstraints() {
        assertTrue(IAAAPrompts.verificationRetry("example").contains("reason: example"))
        assertTrue(IAAAPrompts.verificationRetry("example").contains("Do not make self-verification claims."))
        assertTrue(IAAAPrompts.truncatedReply().contains("shorter COMPLETE verbatim source sentences"))
    }
}
