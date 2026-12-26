package org.ecangi.agent.iaaa.perf

import org.junit.Assert.assertEquals
import org.junit.Test

/** Android's counts themselves are read in PaceDeviceTest. */
class PhoneUseReaderTest {
    @Test fun `a network that is not counted is not negative`() {
        assertEquals(0L, PhoneUseReader.known(-1))
        assertEquals(12L, PhoneUseReader.known(12))
    }

    @Test fun `a phone that counts nothing for a running app does not make its work free`() {
        assertEquals(340L, PhoneUseReader.cpu(0, 340))
        assertEquals(90_000L, PhoneUseReader.cpu(90_000, 340))
    }
}
