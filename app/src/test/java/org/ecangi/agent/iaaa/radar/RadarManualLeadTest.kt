package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadarManualLeadTest {
    @Test fun suppliedUrlNeverProvesVacancyOrEligibilityAndTrackingIsNotStored() {
        val record = requireNotNull(RadarManualLead.create(
            "Project expansion", "https://www.undp.org/lebanon", RADAR_NOW))
        assertEquals(Verification.UNVERIFIED, record.verification)
        assertEquals(NoticeCategory.STRATEGIC_TARGET, record.notice.category)
        assertNull(record.notice.deadline)
        assertNull(RadarManualLead.create("title", "https://example.org/?secret=private", RADAR_NOW))
        assertNull(RadarManualLead.create("title", "http://example.org", RADAR_NOW))
    }
}
