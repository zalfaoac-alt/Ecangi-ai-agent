package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarWorkerTest {
    @Test fun missingOrNegativeGenerationCannotTriggerWork() {
        assertFalse(RadarWorker.validGeneration(-1))
        assertFalse(RadarWorker.validGeneration(Long.MIN_VALUE))
        assertTrue(RadarWorker.validGeneration(0))
        assertTrue(RadarWorker.validGeneration(7))
    }
}
