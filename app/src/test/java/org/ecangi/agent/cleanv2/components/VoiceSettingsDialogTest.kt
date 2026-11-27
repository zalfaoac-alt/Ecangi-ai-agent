package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.VoiceSettings
import org.junit.Assert.assertNotEquals
import org.junit.Test

class VoiceSettingsDialogTest {
    @Test fun theTwoRecognitionChoicesReadDifferently() =
        assertNotEquals(VoiceSettings.label(VoiceSettings.Recognition.LOCAL, null), VoiceSettings.label(VoiceSettings.Recognition.CLOUD, null))
}
