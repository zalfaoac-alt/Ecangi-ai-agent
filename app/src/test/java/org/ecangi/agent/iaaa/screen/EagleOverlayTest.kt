package org.ecangi.agent.iaaa.screen

import org.junit.Assert.*
import org.junit.Test

class EagleOverlayTest {
    @Test fun stoppedStateIsShownInWords() {
        assertNotEquals(EagleOverlay.STOP_LABEL, EagleOverlay.STOPPED_LABEL)
        assertTrue(EagleOverlay.STOPPED_LABEL.contains("متوقف"))
    }

    @Test fun everyMicrophoneStateHasItsOwnLabel() {
        val labels = EagleOverlay.Mic.values().map { EagleOverlay.micLabel(it) }
        assertEquals(labels.size, labels.toSet().size)
        assertTrue(EagleOverlay.micLabel(EagleOverlay.Mic.COLLECTING).contains("الأمر"))
    }

    @Test fun answerCardIsShortAndPlain() {
        assertEquals("فتحت الإعدادات.", EagleOverlay.shorten("**فتحت** الإعدادات [1]."))
        val long = "أ".repeat(500)
        assertEquals(401, EagleOverlay.shorten(long).length)
    }
}
