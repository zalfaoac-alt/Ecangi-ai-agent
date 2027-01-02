package org.ecangi.agent.iaaa.meaning

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Test

class MeaningWorkerTest {
    @Test fun theModelIsBroughtOnlyOverANetworkThatCostsHimNothingUnlessHeSaidOtherwise() {
        assertEquals(NetworkType.UNMETERED, MeaningWorker.network(here = false, anyAllowed = false))
        assertEquals(NetworkType.CONNECTED, MeaningWorker.network(here = false, anyAllowed = true))
        assertEquals("what is on the phone needs none", NetworkType.NOT_REQUIRED,
            MeaningWorker.network(here = true, anyAllowed = false))
    }
}
