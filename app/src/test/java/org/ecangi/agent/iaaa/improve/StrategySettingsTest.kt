package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StrategySettingsTest {
    @Test fun rejectsUnknownKeysAndOutOfRangeValues() {
        val valid = mapOf("paths" to 2, "retrievalDepth" to 2, "reviewThreshold" to 90)
        assertNotNull(StrategySettings.parse(valid))
        assertNull(StrategySettings.parse(valid + ("stop" to 0)))
        assertNull(StrategySettings.parse(valid + ("budget" to 0)))
        assertNull(StrategySettings.parse(valid - "paths"))
        assertNull(StrategySettings.parse(valid + ("paths" to 0)))
        assertNull(StrategySettings.parse(valid + ("reviewThreshold" to 75)))
    }

    @Test fun finiteGridIsUniqueAndAllValuesRoundTrip() {
        val all = StrategySettings.domain()
        assertEquals(80, all.size)
        assertEquals(all.size, all.distinct().size)
        all.forEach { assertEquals(it, StrategySettings.parse(it.fields())) }
    }
}
