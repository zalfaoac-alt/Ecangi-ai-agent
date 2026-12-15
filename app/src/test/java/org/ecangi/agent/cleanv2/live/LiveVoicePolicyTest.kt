package org.ecangi.agent.cleanv2.live

import org.junit.Assert.*
import org.junit.Test

class LiveVoicePolicyTest {
    @Test fun modelSpecificButNotSharedQuotaMayTrySecondModel() {
        assertEquals(LiveEngine.SECONDARY, LiveEngine.PRIMARY.next(LiveVoicePolicy.status(429, "MODEL_QUOTA_EXHAUSTED")))
        assertEquals(LiveEngine.ANDROID_TTS, LiveEngine.PRIMARY.next(LiveVoicePolicy.status(429)))
        assertEquals(LiveEngine.ANDROID_TTS, LiveEngine.SECONDARY.next(LiveError.PROVIDER))
        assertNull(LiveEngine.PRIMARY.next(LiveError.STOPPED))
    }

    @Test fun idleBoundaryIsExactly120SecondsFromLastActivity() {
        assertFalse(LiveVoicePolicy.idle(120_009L, 10L))
        assertTrue(LiveVoicePolicy.idle(120_010L, 10L))
        assertNull(LiveEngine.PRIMARY.next(LiveError.IDLE))
    }
}
