package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeFirstSectionTest {
    @Test fun onlyVerifiedZeroPriceProviderCanEnableQualificationAfterConfirmation() {
        for (slot in FreeProviderSlot.entries) {
            assertFalse(freeProfileCanQualify(slot, confirmedFree = false, busy = false))
            assertFalse(freeProfileCanQualify(slot, confirmedFree = true, busy = true))
            if (slot == FreeProviderSlot.OPEN_ROUTER)
                assertTrue(freeProfileCanQualify(slot, confirmedFree = true, busy = false))
            else assertFalse(freeProfileCanQualify(slot, confirmedFree = true, busy = false))
        }
    }
}
