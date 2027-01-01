package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class RadarManualScreenTest {
    @Test fun emptyOrInvalidSourceCannotEnableLocalImport() {
        assertNull(manualPreview("", "https://example.org", RADAR_NOW))
        assertNull(manualPreview("title", "not a URL", RADAR_NOW))
        assertEquals(Verification.UNVERIFIED, manualPreview("title", "https://example.org", RADAR_NOW)?.verification)
    }
}
