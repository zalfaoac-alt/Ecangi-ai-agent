package org.ecangi.agent.iaaa.perf

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietWorkTest {
    @Test fun `unasked work waits for the battery and for a network when it needs one`() {
        assertTrue(QuietWork.local().requiresBatteryNotLow())
        assertEquals(NetworkType.NOT_REQUIRED, QuietWork.local().requiredNetworkType)
        assertTrue(QuietWork.online().requiresBatteryNotLow())
        assertEquals(NetworkType.CONNECTED, QuietWork.online().requiredNetworkType)
    }
}
