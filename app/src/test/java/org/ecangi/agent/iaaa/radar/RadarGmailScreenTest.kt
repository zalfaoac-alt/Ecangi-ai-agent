package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.SessionToolApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class RadarGmailScreenTest {
    @Test fun eachUserSearchUsesSeparateConnectorAndGenerationBoundState() {
        val first = RadarGmailSession(SessionToolApproval(), 4, "owner query")
        val second = RadarGmailSession(SessionToolApproval(), 5, "new query")
        assertEquals(4L, first.generation)
        assertEquals("owner query", first.query)
        assertNotSame(first.connector, second.connector)
        assertNotSame(first.boundary, second.boundary)
    }
}
