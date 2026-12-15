package org.ecangi.agent.cleanv2.live

import org.junit.Assert.*
import org.junit.Test

class LiveVoiceEntryTest {
    @Test fun voiceHandoffCannotReplaceDraftOrAttachAnExistingFile() {
        assertTrue(canReviewLiveDraft(false, "", null, false))
        assertFalse(canReviewLiveDraft(false, "owner's existing draft", null, false))
        assertFalse(canReviewLiveDraft(false, "", "fixture.pdf", false))
        assertFalse(canReviewLiveDraft(true, "", null, false))
        assertFalse(canReviewLiveDraft(false, "", null, true))
    }
}
