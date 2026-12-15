package org.ecangi.agent.cleanv2.live

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveVoiceChooserTest {
    @Test fun chooserExposesOnlyTheTwoExplicitOwnerVoiceSelections() {
        assertEquals(listOf(LiveVoice.Sulafat, LiveVoice.Algieba), offeredLiveVoices)
    }
}
