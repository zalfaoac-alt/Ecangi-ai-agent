package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleOverlayTest {
    @Test fun theStopAndStoppedLabelsAreDistinctAndHonest() {
        assertNotEquals(EagleOverlay.STOP_LABEL, EagleOverlay.STOPPED_LABEL)
        assertTrue(speaking("ar") { EagleOverlay.STOPPED_LABEL }.contains("متوقف"))
    }
}
