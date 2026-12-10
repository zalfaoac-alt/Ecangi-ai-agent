package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingButtonsTest {
    @Test fun floatingButtonsAreOffUntilTheOwnerTurnsThemOn() {
        assertFalse(FloatingButtons.shownBy(null))
        assertFalse(FloatingButtons.shownBy(false))
        assertTrue(FloatingButtons.shownBy(true))
    }
}
