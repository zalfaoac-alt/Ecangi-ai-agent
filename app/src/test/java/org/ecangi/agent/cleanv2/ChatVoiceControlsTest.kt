package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatVoiceControlsTest {
    @Test fun dictationAndConversationUseSeparateEntrypoints() {
        val actions = mutableListOf<String>()
        val controls = ChatVoiceControls(false, { actions += "stop" }, { actions += "dictation" }, { actions += "talk" })
        controls.dictation()
        controls.finishDictation()
        controls.conversation()
        assertEquals(listOf("dictation", "stop", "talk"), actions)
    }
}
