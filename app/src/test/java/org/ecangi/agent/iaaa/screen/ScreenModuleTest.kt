package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenModuleTest {
    @Test fun moduleIdIsStable() = assertEquals("screen", ScreenModule.ID)
}
