package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleOverlayTest {
    @Test fun theStopAndStoppedLabelsAreDistinctAndHonest() {
        assertNotEquals(EagleOverlay.STOP_LABEL, EagleOverlay.STOPPED_LABEL)
        assertTrue(EagleOverlay.STOPPED_LABEL.contains("متوقف"))
    }
}
