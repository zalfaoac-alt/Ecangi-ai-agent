package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceOutputMuteButtonTest {
    @Test fun accessibleActionIdentifiesMutingAndUnmutingOutput() {
        assertEquals(R.string.eagle_mute_output, voiceOutputMuteActionLabel(false))
        assertEquals(R.string.eagle_unmute_output, voiceOutputMuteActionLabel(true))
    }
}
