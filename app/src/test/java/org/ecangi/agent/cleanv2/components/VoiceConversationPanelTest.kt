package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.VoiceTurnState.Phase
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceConversationPanelTest {
    @Test fun listeningThinkingAndPlaybackHaveDistinctLabels() {
        assertEquals(Phase.entries.size, Phase.entries.map(::voiceStatus).toSet().size)
    }
}
