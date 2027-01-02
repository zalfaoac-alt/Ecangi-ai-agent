package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class StampTest {
    private val beirut = ZoneId.of("Asia/Beirut")

    @Test fun timesAreEnglishAndLocal() {
        assertEquals("Dec 12, 2026, 9:40 PM", Stamp.full(Instant.parse("2026-12-12T19:40:00Z").toEpochMilli(), beirut))
        assertEquals("Dec 11, 8:56 AM", Stamp.short(Instant.parse("2026-12-11T06:56:00Z"), beirut))
    }

    @Test fun aReportTimeSurvivesTheSecretFilterThatMaskedRawMilliseconds() {
        val ms = Instant.parse("2026-12-12T19:40:00Z").toEpochMilli()
        assertTrue(SecretFilter.mask("last check: $ms").contains("•••"))
        assertEquals("last check: " + Stamp.full(ms, beirut),
            SecretFilter.mask("last check: " + Stamp.full(ms, beirut)))
    }
}
