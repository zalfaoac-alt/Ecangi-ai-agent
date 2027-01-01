package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertTrue
import org.junit.Test

class EagleAccessibilityServiceTest {
    /** The service itself runs on the device (emulator/phone); on the JVM only the shared Stop flag is checked. */
    @Test fun stopFlagIsShared() {
        ScreenPolicy.stopped.set(true)
        assertTrue(ScreenPolicy.stopped.get())
        ScreenPolicy.stopped.set(false)
    }
}
