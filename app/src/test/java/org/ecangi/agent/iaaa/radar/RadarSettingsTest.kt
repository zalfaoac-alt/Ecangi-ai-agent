package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadarSettingsTest {
    @Test fun weightsInputCannotBeSavedWhenInvalidOrIncomplete() {
        val defaults = MatchWeights()
        val values = defaults.values.mapValues { it.value.toString() }
        assertEquals(defaults, validRadarWeights(values))
        assertNull(validRadarWeights(values + (MatchCriterion.SKILLS to "wrong")))
        assertNull(validRadarWeights(values + (MatchCriterion.SKILLS to "99")))
    }
}
