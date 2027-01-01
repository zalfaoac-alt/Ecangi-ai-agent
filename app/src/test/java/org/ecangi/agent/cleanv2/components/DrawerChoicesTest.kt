package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerChoicesTest {
    @Test fun theVoiceIsNamedByItsPlace() = speaking("en") {
        assertEquals("2/4", voiceName(2, 4))
        assertEquals("the phone’s voice", voiceName(0, 4))
        assertEquals("no other voice installed for this language", voiceName(0, 0))
    }
}
