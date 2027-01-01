package org.ecangi.agent.iaaa.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class DynamicProviderQuotaWorkerTest {
    @Test fun workHasStableIdentityAndAValidPeriodicInterval() {
        assertEquals("eagle-provider-quota-monitor", DynamicProviderQuotaWorker.WORK)
        assertTrue(TimeUnit.HOURS.toMinutes(DynamicProviderQuotaWorker.HOURS) >= 15)
    }
}
