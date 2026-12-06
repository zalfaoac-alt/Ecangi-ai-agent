package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.ToolPermission
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenModuleTest {
    @Test fun moduleIdIsStable() = assertEquals("screen", ScreenModule.ID)

    @Test fun screenMutationsCannotBeOfferedAsReadOnlyTools() {
        assertEquals(ToolPermission.READ_ONLY, ScreenModule.permissionFor("screen_read"))
        (ScreenTools.NAMES - "screen_read").forEach { tool ->
            assertEquals(tool, ToolPermission.ACTION_GATE_REQUIRED, ScreenModule.permissionFor(tool))
        }
        assertEquals(ToolPermission.FORBIDDEN, ScreenModule.permissionFor("unknown"))
    }
}
