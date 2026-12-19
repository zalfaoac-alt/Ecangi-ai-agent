package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LiveTuningTest {
    @Test fun configuredServerSilenceExceedsTheReportedThreeSecondPause() {
        assertTrue(LiveTuning.SILENCE_DURATION_MS > 3000)
    }
    @Test fun aPauseInsideASentenceDoesNotEndTheTurnAndOwnerSpeechInterrupts() {
        assertTrue(LiveTuning.SILENCE_DURATION_MS >= 1200)
        assertTrue(LiveTuning.PREFIX_PADDING_MS in 20..50)
        assertTrue(LiveTuning.INTERRUPTIONS)
        assertTrue(LiveTuning.START_SENSITIVITY_LOW && LiveTuning.END_SENSITIVITY_LOW)
        assertTrue(LiveTuning.describe().contains("interrupt=true"))
    }
}

class VoiceInstructionTest {
    @Test fun theVoiceKnowsItIsEaglesVoiceAndRoutesPhoneWorkThroughTheTool() {
        val text = VoiceProfile.instruction(VoiceProfile.Language.MSA, null)
        assertTrue(text.contains("ask_eagle"))
        assertFalse(text.contains("Voice Lab"))
    }
}
