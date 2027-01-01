package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PressFeedbackTest {
    @Test fun aPressedButtonSinksAndADisabledOneDoesNot() {
        assertEquals(PressFeedback.PRESSED_SCALE, PressFeedback.scale(pressed = true, enabled = true))
        assertEquals(1f, PressFeedback.scale(pressed = false, enabled = true))
        assertEquals(1f, PressFeedback.scale(pressed = true, enabled = false))
    }
}
