package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.junit.Assert.assertEquals
import org.junit.Test

class PromisesPresentationTest {
    @Test fun anAvailableOlderBatchDoesNotTurnPartialCoverageIntoSuccess() {
        assertEquals(R.string.promises_scan_partial, PromisesPresentation.scanNotice(1, false, true).resource)
    }
}
