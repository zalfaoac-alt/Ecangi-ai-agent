package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleModuleTest {
    @Test fun idIsStable() { assertEquals("schedule", ScheduleModule.ID) }
}
