package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarModuleTest {
    @Test fun lifecycleHasNoModelCallableToolsOrAutomaticExternalActions() {
        val calls = mutableListOf<String>()
        val module = RadarModule({ calls += "start" }, { calls += "stop" })
        assertEquals("radar", module.id)
        assertTrue(module.tools.isEmpty())
        assertTrue(module.toolPermissions.isEmpty())
        module.start()
        module.stop()
        assertEquals(listOf("start", "stop"), calls)
    }
}
