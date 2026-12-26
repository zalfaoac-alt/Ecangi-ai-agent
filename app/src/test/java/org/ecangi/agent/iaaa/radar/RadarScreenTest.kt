package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarScreenTest {
    @Test fun partialCoverageIsVisibleInEverySupportedLanguage() {
        val state = RadarState(lastScanState = ScanState.DEGRADED, sourcesWithMore = setOf("source"))
        assertTrue(radarScanLabel(state, true).contains("لم تُقرأ"))
        assertTrue(speaking("fr") { radarScanLabel(state, false) }.contains("non lus"))
        assertTrue(speaking("en") { radarScanLabel(state, false) }.contains("Unread results"))
        assertFalse(radarScanLabel(state, true).contains("اكتمل"))
    }
}
