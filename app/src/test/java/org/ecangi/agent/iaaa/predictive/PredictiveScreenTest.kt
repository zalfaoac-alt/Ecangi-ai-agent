package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PredictiveScreenTest {
    @Test fun projectionAndEvidenceHaveDifferentLabelsAndEveryKindHasASeparateDescription() {
        assertEquals(PredictionKind.entries.size, PredictionKind.entries.map(::predictionLabel).distinct().size)
        assertEquals(R.string.predictive_hypothesis, confidenceLabel(Confidence.HYPOTHESIS))
        assertNotEquals(confidenceLabel(Confidence.SOURCE_BACKED), confidenceLabel(Confidence.HYPOTHESIS))
        assertEquals(EvidenceKind.entries.size, EvidenceKind.entries.map(::evidenceLabel).distinct().size)
    }
}
