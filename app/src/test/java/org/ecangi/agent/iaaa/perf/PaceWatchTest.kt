package org.ecangi.agent.iaaa.perf

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the watcher sees of a real window is proven in PaceDeviceTest; here: where its record is kept. */
class PaceWatchTest {
    @Test fun `the record is beside the other health records`() = assertEquals("pace.json", PaceLog.NAME)
}
